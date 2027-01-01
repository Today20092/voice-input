#include "s1mini_fast.h"

#include <algorithm>
#include <cctype>
#include <chrono>
#include <climits>
#include <cstdlib>
#include <stdexcept>

namespace {
constexpr size_t MAX_MATCH = 16, MIN_MATCH = 3;

using Clock = std::chrono::steady_clock;
long elapsed_ms(Clock::time_point start) {
    return std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - start).count();
}

std::string piece(const llama_vocab * vocab, llama_token token) {
    char buffer[256];
    const int size = llama_token_to_piece(vocab, token, buffer, sizeof(buffer), 0, false);
    return size > 0 ? std::string(buffer, static_cast<size_t>(size)) : std::string();
}

std::vector<llama_token> tokenize(const llama_vocab * vocab, const std::string & text) {
    const int size = static_cast<int>(text.size());
    const int count = llama_tokenize(vocab, text.data(), size, nullptr, 0, false, true);
    if (count >= 0 || count == INT32_MIN) return {};
    std::vector<llama_token> tokens(static_cast<size_t>(-count));
    if (llama_tokenize(vocab, text.data(), size, tokens.data(), -count, false, true) != -count) return {};
    return tokens;
}

// Lower-case words without punctuation or fillers; owner[i] is the token that wrote text[i].
struct Words {
    std::string text;
    std::vector<int> owner;
    std::string word;
    std::vector<int> word_owner;

    void add(const std::string & value, int token) {
        for (const unsigned char c : value) {
            if (std::isspace(c)) {
                flush();
            } else if (c >= 0x80 || std::isalnum(c)) {
                word += static_cast<char>(std::tolower(c));
                word_owner.push_back(token);
            }
        }
    }

    void flush() {
        const bool you_know = word == "know" && (text == "you" ||
            (text.size() > 3 && text.compare(text.size() - 4, 4, " you") == 0));
        if (you_know) {
            text.resize(text.size() > 3 ? text.size() - 4 : 0);
            owner.resize(text.size());
        } else if (!word.empty() && word != "um" && word != "uh" && word != "like") {
            if (!text.empty()) {
                text += ' ';
                owner.push_back(word_owner.front());
            }
            text += word;
            owner.insert(owner.end(), word_owner.begin(), word_owner.end());
        }
        word.clear();
        word_owner.clear();
    }
};

// Transcript tokens that follow the words written last, nearest to the previous match.
std::vector<llama_token> draft(
        const llama_vocab * vocab, Words output, const Words & source,
        const std::vector<llama_token> & transcript, size_t & cursor, int cap) {
    output.flush();
    size_t next = 0;
    if (!output.text.empty()) {
        size_t best = std::string::npos;
        const size_t longest = std::min(MAX_MATCH, output.text.size());
        for (size_t size = longest; best == std::string::npos && size >= std::min(MIN_MATCH, longest); --size) {
            const auto tail = output.text.substr(output.text.size() - size);
            for (size_t at = source.text.find(tail); at != std::string::npos; at = source.text.find(tail, at + 1)) {
                const size_t end = at + size - 1;
                const auto distance = [&](size_t value) { return std::llabs(static_cast<long long>(value) - static_cast<long long>(cursor)); };
                if (best == std::string::npos || distance(end) < distance(best)) best = end;
            }
        }
        if (best == std::string::npos) return {};
        cursor = best;
        next = static_cast<size_t>(source.owner[best]) + 1;
    }
    std::vector<llama_token> result;
    for (; next < transcript.size() && static_cast<int>(result.size()) < cap; ++next) {
        const auto text = piece(vocab, transcript[next]);
        if (text != " um" && text != " uh") result.push_back(transcript[next]);
    }
    return result;
}
} // namespace

S1FastResult S1FastSession::run(
        llama_model * model, const llama_context_params & params, const std::string & prompt,
        std::vector<llama_token> tokens, int max_new_tokens, const std::atomic_bool & cancelled, int max_draft) {
    // The context is owned locally until the request succeeds, so a failed one is never reused.
    auto context = std::move(context_);
    auto cached = std::move(cached_);
    cached_.clear();
    if (context && (n_ctx_ != params.n_ctx || n_threads_ != params.n_threads)) context.reset();
    if (!context) {
        cached.clear();
        context.reset(llama_init_from_model(model, params));
        if (!context) throw std::runtime_error("context_init_failed");
        n_ctx_ = params.n_ctx;
        n_threads_ = params.n_threads;
    }
    auto * ctx = context.get();
    auto memory = llama_get_memory(ctx);
    const auto * vocab = llama_model_get_vocab(model);
    const auto check = [&](int status, const char * reason) {
        if (cancelled.load()) throw std::runtime_error("cancelled");
        if (status != 0) throw std::runtime_error(reason);
    };

    // S1MiniPrompt layout: the user turn is one control line, then the transcript.
    size_t body = prompt.find("<|im_start|>user\n");
    if (body != std::string::npos) body = prompt.find('\n', prompt.find('\n', body) + 1);
    const size_t body_end = prompt.rfind("<|im_end|>");
    std::vector<llama_token> fixed, transcript;
    if (body != std::string::npos && body_end != std::string::npos && body < body_end) {
        fixed = tokenize(vocab, prompt.substr(0, body + 1));
        transcript = tokenize(vocab, prompt.substr(body + 1, body_end - body - 1));
    }
    const size_t fixed_size = static_cast<size_t>(
        std::mismatch(fixed.begin(), fixed.end(), tokens.begin(), tokens.end()).first - fixed.begin());

    S1FastResult result;
    const auto prefill_started = Clock::now();
    size_t keep = static_cast<size_t>(
        std::mismatch(cached.begin(), cached.end(), tokens.begin(), tokens.end()).first - cached.begin());
    keep = std::min(keep, tokens.size() - 1); // The last prompt token must run again to produce logits.
    if (!cached.empty() && !llama_memory_seq_rm(memory, 0, static_cast<llama_pos>(keep), -1)) {
        llama_memory_clear(memory, true);
        keep = 0;
    }
    result.reused = static_cast<int>(keep);
    check(llama_decode(ctx, llama_batch_get_one(tokens.data() + keep, static_cast<int32_t>(tokens.size() - keep))),
          "prefill_failed");
    result.prefill_ms = elapsed_ms(prefill_started);

    const auto decode_started = Clock::now();
    struct Sampler {
        llama_sampler * value = llama_sampler_init_greedy();
        ~Sampler() { if (value) llama_sampler_free(value); }
    } sampler;
    if (!sampler.value) throw std::runtime_error("sampler_init_failed");
    struct Batch {
        llama_batch value;
        explicit Batch(int size) : value(llama_batch_init(size, 0, 1)) {}
        ~Batch() { llama_batch_free(value); }
    } batch(max_draft + 1);

    Words source, output;
    for (size_t i = 0; i < transcript.size(); ++i) source.add(piece(vocab, transcript[i]), static_cast<int>(i));
    source.flush();
    size_t cursor = 0;
    const auto emit = [&](llama_token token) {
        result.tokens.push_back(token);
        output.add(piece(vocab, token), 0);
    };
    int n_past = static_cast<int>(tokens.size());
    llama_token pending = 0;
    if (max_new_tokens > 0) pending = llama_sampler_sample(sampler.value, ctx, -1);
    while (static_cast<int>(result.tokens.size()) < max_new_tokens && !llama_vocab_is_eog(vocab, pending)) {
        check(0, "");
        const int room = static_cast<int>(llama_n_ctx(ctx)) - n_past;
        if (room <= 0) throw std::runtime_error("decode_failed");
        emit(pending);
        const int cap = std::min({max_draft, room - 1,
                                  max_new_tokens - static_cast<int>(result.tokens.size())});
        const auto guess = cap > 0 ? draft(vocab, output, source, transcript, cursor, cap)
                                   : std::vector<llama_token>();
        const int drafted = static_cast<int>(guess.size());
        batch.value.n_tokens = drafted + 1;
        for (int i = 0; i <= drafted; ++i) {
            batch.value.token[i] = i == 0 ? pending : guess[i - 1];
            batch.value.pos[i] = n_past + i;
            batch.value.n_seq_id[i] = 1;
            batch.value.seq_id[i][0] = 0;
            batch.value.logits[i] = true;
        }
        check(llama_decode(ctx, batch.value), "decode_failed");
        ++result.decode_calls;
        result.drafted += drafted;
        ++n_past;
        int i = 0;
        for (;; ++i) {
            pending = llama_sampler_sample(sampler.value, ctx, i);
            if (i == drafted || pending != guess[i] || llama_vocab_is_eog(vocab, pending)) break;
            emit(pending);
            ++n_past;
            ++result.accepted;
        }
        if (i < drafted && !llama_memory_seq_rm(memory, 0, n_past, -1)) throw std::runtime_error("decode_failed");
    }
    check(0, "");
    result.decode_ms = elapsed_ms(decode_started);

    // Keep only the fixed instructions, so no dictated tokens stay addressable for the next request.
    // A refused trim drops the whole context.
    if (llama_memory_seq_rm(memory, 0, static_cast<llama_pos>(fixed_size), -1)) {
        tokens.resize(fixed_size);
        cached_ = std::move(tokens);
        context_ = std::move(context);
    }
    return result;
}
