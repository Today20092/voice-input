// Proof for S1 fast mode on public made-up texts. Runs the app's s1mini_fast.cpp against plain greedy decoding.
// Usage: s1_fast_proof PINNED_S1_MODEL [threads]
#include "s1mini_fast.h"
#include <chrono>
#include <algorithm>
#include <cctype>
#include <iostream>
#include <memory>
#include <sstream>
#include <stdexcept>
#include <string>

using Clock = std::chrono::steady_clock;
static long elapsed(Clock::time_point started) {
    return std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - started).count();
}
static void require(bool value, const std::string & reason) {
    if (!value) throw std::runtime_error(reason);
}

static const std::vector<std::string> TEXTS = {
    "um can you send me the the notes from yesterday like before lunch please",
    "Let's meet on Tuesday, no sorry, Wednesday at three thirty, you know, in the small room.",
    "i need two bags of rice one bag of flour and uh a box of tea no make that two boxes of tea",
    "Please water the plants on the balcony while I am away. The basil needs a little every day, "
    "but, um, the cactus does not need any at all.",
    "so the train was late again this morning and i missed the start of the meeting can you tell me "
    "what you decided about the budget i mean the budget for the garden not the one for the office",
    "The bakery opens at seven, uh, I mean eight on Sundays. If you want the sourdough you should, like, "
    "go early because it usually sells out before ten o'clock. They also do a very good rye loaf on Fridays.",
    "so for the next release we need to review the recording flow and make sure that people can "
    "cancel a dictation and try again without losing the previous result please check the model "
    "download screen as well because the connection sometimes drops before the last file finishes "
    "after that we should compare the cleanup timings on the same phone using the same text each "
    "time and keep the short examples separate from the longer notes if the new method changes "
    "any punctuation record that as a mismatch rather than quietly ignoring it then send the "
    "summary after everyone has reviewed the results tomorrow morning",
    "Okay, here are my notes from the planning meeting for the community library open day next "
    "month. We agreed that the morning should focus on families, while the afternoon gives adults "
    "time to explore the local history collection without having to compete with the storytelling "
    "sessions. At the entrance we need a clear welcome desk where volunteers can explain the "
    "schedule, point out the quiet room, and help visitors find the accessible route to the upstairs "
    "gallery. Please check that the lift is working before we print the final signs. "
    "The craft workshop will use recycled paper and washable paint, but we should keep the glue "
    "and scissors on a separate table so younger children can ask for help rather than reaching "
    "across the materials. Someone suggested making bookmarks with pictures of favorite places in "
    "the neighborhood, which sounds more practical than the original plan for large cardboard models. "
    "For refreshments we can offer water, tea, coffee and a small selection of packaged snacks. "
    "We still need to confirm the ingredient labels and arrange separate bins for recycling. "
    "During the lunch break one volunteer should stay near the entrance while the others take "
    "turns eating. Nobody should be expected to work the entire day without a proper rest. "
    "After the afternoon talk we want a short question session, followed by a chance to look "
    "at the photographs on the display boards. Please ask the speaker whether we can provide "
    "printed captions for people who have difficulty hearing, and whether the slides can be shared "
    "on the library website afterward. Finally, we need a simple closing checklist for returning "
    "chairs, checking borrowed equipment, collecting feedback cards and making sure that visitors "
    "have taken their coats and bags before the building closes.",
    "okay um here are my notes from the planning meeting for the community library open day next "
    "month we agreed that the morning should focus on families while the afternoon gives adults "
    "time to explore the local history collection the craft workshop will use recycled paper and "
    "washable paint but we should keep the glue and scissors on a separate table so younger children "
    "can ask for help rather than reaching across the materials someone suggested making bookmarks "
    "with pictures of favorite places in the neighborhood which sounds more practical than the "
    "original plan for large cardboard models for refreshments we can offer water tea coffee and a "
    "small selection of packaged snacks we still need to confirm the ingredient labels and arrange "
    "separate bins for recycling",
};

static std::string prompt(const std::string & text, const char * styling = "casual") {
    return "<|im_start|>system\nYou are a text normalizer for speech-to-text transcripts. The input begins "
        "with a control line specifying the styling, structure, and context settings; clean the "
        "transcript to match those settings and output only the cleaned text.<|im_end|>\n<|im_start|>user\n"
        "[Styling: " + std::string(styling) + "] [Structure: prose] [Context: general]\n" + text +
        "<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n";
}

static std::vector<llama_token> tokenize(const llama_vocab * vocab, const std::string & text) {
    const int count = -llama_tokenize(vocab, text.data(), text.size(), nullptr, 0, false, true);
    require(count > 0, "tokenize_size_failed");
    std::vector<llama_token> tokens(count);
    require(llama_tokenize(vocab, text.data(), text.size(), tokens.data(), count, false, true) == count, "tokenize_failed");
    return tokens;
}

static std::string decode_text(const llama_vocab * vocab, const std::vector<llama_token> & tokens) {
    std::string text;
    char buffer[256];
    for (const auto token : tokens) {
        const int size = llama_token_to_piece(vocab, token, buffer, sizeof(buffer), 0, false);
        if (size > 0) text.append(buffer, size);
    }
    return text;
}

struct Abort {
    std::atomic_bool cancelled{false};
    int calls = 0;
    int fail_at = 0;     // 0 = never
    bool cancel = false; // cancel instead of a plain decode failure
};

static llama_context_params context_params(uint32_t n_ubatch, int threads, Abort & abort, uint32_t n_ctx = 2048) {
    auto params = llama_context_default_params();
    params.n_ctx = params.n_batch = n_ctx;
    params.n_ubatch = n_ubatch;
    params.n_threads = params.n_threads_batch = threads;
    params.abort_callback = [](void * value) {
        auto & state = *static_cast<Abort *>(value);
        if (state.fail_at && ++state.calls >= state.fail_at) {
            if (state.cancel) state.cancelled = true;
            return true;
        }
        return state.cancelled.load();
    };
    params.abort_callback_data = &abort;
    return params;
}

// The app's normal path. split > 0 decodes the prompt in two parts, which is the batch shape of a reused prefix.
static std::vector<llama_token> plain(llama_model * model, const llama_context_params & params,
        std::vector<llama_token> input, int limit, size_t split = 0) {
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx(llama_init_from_model(model, params), llama_free);
    require(ctx != nullptr, "context_init_failed");
    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(llama_sampler_init_greedy(), llama_sampler_free);
    if (split) require(llama_decode(ctx.get(), llama_batch_get_one(input.data(), split)) == 0, "prefill_failed");
    require(llama_decode(ctx.get(), llama_batch_get_one(input.data() + split, input.size() - split)) == 0, "prefill_failed");
    const auto * vocab = llama_model_get_vocab(model);
    std::vector<llama_token> result;
    while (static_cast<int>(result.size()) < limit) {
        llama_token token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        result.push_back(token);
        require(llama_decode(ctx.get(), llama_batch_get_one(&token, 1)) == 0, "decode_failed");
    }
    return result;
}

// Why two batch shapes disagree: both candidates' logits at the first differing position, under each shape.
static void explain(llama_model * model, const llama_context_params & params, const std::vector<llama_token> & input,
        const std::vector<llama_token> & a, const std::vector<llama_token> & b, size_t split) {
    size_t at = 0;
    while (at < a.size() && at < b.size() && a[at] == b[at]) ++at;
    if (at >= a.size() || at >= b.size()) return;
    for (const size_t shape : {size_t(0), split}) {
        std::unique_ptr<llama_context, decltype(&llama_free)> ctx(llama_init_from_model(model, params), llama_free);
        auto tokens = input;
        if (shape) require(llama_decode(ctx.get(), llama_batch_get_one(tokens.data(), shape)) == 0, "prefill_failed");
        require(llama_decode(ctx.get(), llama_batch_get_one(tokens.data() + shape, tokens.size() - shape)) == 0, "prefill_failed");
        for (size_t i = 0; i < at; ++i) {
            llama_token token = a[i];
            require(llama_decode(ctx.get(), llama_batch_get_one(&token, 1)) == 0, "decode_failed");
        }
        const float * logits = llama_get_logits_ith(ctx.get(), -1);
        std::cout << "     outputToken=" << at << " promptSplit=" << shape << " logit(whole)=" << logits[a[at]]
            << " logit(split)=" << logits[b[at]] << " margin=" << logits[a[at]] - logits[b[at]] << std::endl;
    }
}

static std::string words_only(const std::string & text) {
    std::string spaced;
    for (const unsigned char c : text) {
        if (std::isalnum(c)) spaced += static_cast<char>(std::tolower(c));
        else if (std::isspace(c) || c == '-') spaced += ' ';
    }
    std::istringstream in(spaced);
    std::string word, result;
    while (in >> word) result += word + ' ';
    return result;
}

static std::string difference(const std::string & a, const std::string & b) {
    if (a == b) return "same";
    // Show the first differing word if any, else the first differing character.
    const auto x = words_only(a), y = words_only(b);
    const auto & left = x == y ? a : x;
    const auto & right = x == y ? b : y;
    size_t at = 0;
    while (at < left.size() && at < right.size() && left[at] == right[at]) ++at;
    const size_t from = at > 40 ? at - 40 : 0;
    return std::string(x == y ? "case/punctuation only" : "WORDS DIFFER") +
        " | A: ..." + left.substr(from, 90) + " | B: ..." + right.substr(from, 90);
}

static std::string caught(S1FastSession & session, llama_model * model, const llama_context_params & params,
        const std::string & text, Abort & abort) {
    try {
        session.run(model, params, text, tokenize(llama_model_get_vocab(model), text), 768, abort.cancelled);
    } catch (const std::runtime_error & error) {
        return error.what();
    }
    return "no_error";
}

int main(int argc, char ** argv) {
    try {
        require(argc == 2 || argc == 3, "Usage: s1_fast_proof PINNED_S1_MODEL [threads]");
        const int threads = argc == 3 ? std::stoi(argv[2]) : 4;
        llama_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
        llama_backend_init();
        auto model_params = llama_model_default_params();
        model_params.n_gpu_layers = 0;
        std::unique_ptr<llama_model, decltype(&llama_model_free)> model(
            llama_model_load_from_file(argv[1], model_params), llama_model_free);
        require(model != nullptr, "model_load_failed");
        const auto * vocab = llama_model_get_vocab(model.get());
        constexpr int limit = 768;
        int failures = 0;
        Abort abort;
        const auto p32 = context_params(32, threads, abort), p512 = context_params(512, threads, abort);

        int same32 = 0, split_differs = 0, fresh_differs = 0, reused_differs = 0, ub_exact = 0, ub_punct = 0, ub_words = 0;
        size_t fixed = 0;
        S1FastSession kept;
        std::vector<std::vector<llama_token>> expected;
        for (size_t i = 0; i < TEXTS.size(); ++i) {
            const auto text = prompt(TEXTS[i]);
            const auto input = tokenize(vocab, text);
            std::istringstream count(TEXTS[i]);
            std::string word;
            int words = 0;
            while (count >> word) ++words;

            const auto base32 = plain(model.get(), p32, input, limit);
            const auto base512 = plain(model.get(), p512, input, limit);
            S1FastSession fresh;
            const auto first = fresh.run(model.get(), p32, text, input, limit, abort.cancelled);
            const auto reused = kept.run(model.get(), p32, text, input, limit, abort.cancelled);
            expected.push_back(reused.tokens);
            // Same prompt again: only the fixed instructions may still be in memory.
            const auto again = fresh.run(model.get(), p32, text, input, limit, abort.cancelled);
            fixed = again.reused;
            require(fixed > 0 && fixed + TEXTS[i].size() / 8 < input.size(), "dictation_kept_in_context");
            require(again.tokens == reused.tokens, "repeat_differs");
            std::vector<llama_token> split;
            if (reused.reused) split = plain(model.get(), p32, input, limit, reused.reused);

            fresh_differs += first.tokens != base32;
            reused_differs += reused.tokens != base32;
            split_differs += reused.reused && split != base32;
            same32 += reused.tokens == base32;
            const auto a = decode_text(vocab, base512), b = decode_text(vocab, base32);
            if (a == b) ++ub_exact;
            else if (words_only(a) == words_only(b)) ++ub_punct;
            else ++ub_words;
            std::cout << "case=" << i << " words=" << words << " promptTokens=" << input.size()
                << " outputTokens=" << base32.size() << " reused=" << reused.reused
                << " drafted=" << reused.drafted << " accepted=" << reused.accepted
                << " decodeCalls=" << reused.decode_calls << "\n"
                << "  a) fresh+draft vs plain32: " << difference(b, decode_text(vocab, first.tokens)) << "\n"
                << "  a) reused+draft vs plain32: " << difference(b, decode_text(vocab, reused.tokens)) << "\n"
                << "  a) split prefill, no draft, vs plain32: "
                << (reused.reused ? difference(b, decode_text(vocab, split)) : std::string("n/a")) << "\n"
                << "  b) plain512 vs plain32: " << difference(a, b) << "\n"
                << "  b) plain512 vs fast: " << difference(a, decode_text(vocab, reused.tokens)) << std::endl;
            if (reused.reused && split != base32) explain(model.get(), p32, input, base32, split, reused.reused);
        }
        std::cout << "SUMMARY a) texts=" << TEXTS.size() << " fastEqualsPlain32=" << same32
            << " freshDraftDiffers=" << fresh_differs << " reusedDraftDiffers=" << reused_differs
            << " splitPrefillDiffers=" << split_differs << "\n"
            << "SUMMARY b) ub32 vs ub512: identical=" << ub_exact << " casePunctOnly=" << ub_punct
            << " wordsDiffer=" << ub_words << std::endl;

        // b) more long variants, n_ubatch 32 against 512 only: the issue saw a phrase move to the next sentence.
        std::string bare;
        for (const unsigned char c : TEXTS[7]) if (c != '.' && c != ',') bare += static_cast<char>(std::tolower(c));
        int variants = 0, variant_differs = 0;
        for (const auto & source : {TEXTS[7], bare, TEXTS[6] + " " + bare}) {
            for (const char * styling : {"casual", "formal"}) {
                const auto input = tokenize(vocab, prompt(source, styling));
                const auto a = decode_text(vocab, plain(model.get(), p512, input, limit));
                const auto b = decode_text(vocab, plain(model.get(), p32, input, limit));
                ++variants;
                variant_differs += a != b;
                std::cout << "b) variant=" << variants << " styling=" << styling << " promptTokens=" << input.size()
                    << " plain512 vs plain32: " << difference(a, b) << std::endl;
            }
        }
        std::cout << "SUMMARY b) variants=" << variants << " differ=" << variant_differs << std::endl;

        // c) another request in between, and a changed control line.
        S1FastSession session;
        session.run(model.get(), p32, prompt(TEXTS[7]), tokenize(vocab, prompt(TEXTS[7])), limit, abort.cancelled);
        for (const auto & text : {prompt(TEXTS[4]), prompt(TEXTS[4], "formal"), prompt(TEXTS[1])}) {
            S1FastSession fresh;
            const auto input = tokenize(vocab, text);
            const auto warm = session.run(model.get(), p32, text, input, limit, abort.cancelled);
            fresh.run(model.get(), p32, prompt("hello there"), tokenize(vocab, prompt("hello there")), limit, abort.cancelled);
            const auto other = fresh.run(model.get(), p32, text, input, limit, abort.cancelled);
            const bool same = warm.tokens == other.tokens;
            failures += !same;
            std::cout << "c) after a different request: sameAsOtherHistory=" << same << " reused=" << warm.reused << std::endl;
        }

        // d) cancel and decode failure at prefill and during generation, then recovery.
        const auto text = prompt(TEXTS[4]);
        for (const bool cancel : {false, true}) {
            for (const int fail_at : {1, 2000}) {
                S1FastSession broken;
                broken.run(model.get(), p32, text, tokenize(vocab, text), limit, abort.cancelled);
                abort.calls = 0;
                abort.fail_at = fail_at;
                abort.cancel = cancel;
                const auto error = caught(broken, model.get(), p32, text, abort);
                const bool fired = abort.calls >= fail_at;
                abort.fail_at = 0;
                abort.cancelled = false;
                const auto next = broken.run(model.get(), p32, text, tokenize(vocab, text), limit, abort.cancelled);
                const std::string wanted = cancel ? "cancelled" : fail_at == 1 ? "prefill_failed" : "decode_failed";
                const bool ok = fired && error == wanted && next.reused == 0 && next.tokens == expected[4];
                failures += !ok;
                std::cout << "d) abortCall=" << fail_at << " error=" << error << " nextReused=" << next.reused
                    << " recovered=" << (next.tokens == expected[4]) << " ok=" << ok << std::endl;
            }
        }

        // e) limits.
        const auto input = tokenize(vocab, text);
        for (const int max_new : {0, 1, 2, 9}) {
            S1FastSession limited;
            const auto fast = limited.run(model.get(), p32, text, input, max_new, abort.cancelled);
            const bool ok = fast.tokens == plain(model.get(), p32, input, max_new);
            failures += !ok;
            std::cout << "e) max_new_tokens=" << max_new << " got=" << fast.tokens.size() << " sameAsPlain=" << ok << std::endl;
        }
        std::string filler = "the garden gate is open";
        while (tokenize(vocab, prompt(filler)).size() < 240) filler += " and the gate is open";
        const auto full = tokenize(vocab, prompt(filler));
        const auto small = context_params(32, threads, abort, 256);
        const int room = 256 - static_cast<int>(full.size());
        require(room > 1, "context_fixture_too_long");
        for (const int max_new : {room - 1, room, room + 1, 768}) {
            std::string plain_error = "ok", fast_error = "ok";
            std::vector<llama_token> a, b;
            try { a = plain(model.get(), small, full, max_new); } catch (const std::runtime_error & e) { plain_error = e.what(); }
            try {
                S1FastSession nearly;
                b = nearly.run(model.get(), small, prompt(filler), full, max_new, abort.cancelled).tokens;
            } catch (const std::runtime_error & e) { fast_error = e.what(); }
            const bool ok = plain_error == fast_error && a == b;
            failures += !ok;
            std::cout << "e) room=" << room << " max_new_tokens=" << max_new << " plain=" << plain_error << "/" << a.size()
                << " fast=" << fast_error << "/" << b.size() << " same=" << ok << std::endl;
        }

        // f) x86 desktop timings, median of three. Normal path: new context, n_ubatch 512, one token per decode.
        for (const size_t i : {size_t(0), size_t(5), size_t(6), size_t(7)}) {
            const auto timed = prompt(TEXTS[i]);
            const auto tokens = tokenize(vocab, timed);
            std::vector<long> normal, fast;
            S1FastSession warm;
            warm.run(model.get(), p32, prompt("hello there"), tokenize(vocab, prompt("hello there")), limit, abort.cancelled);
            for (int run = 0; run < 3; ++run) {
                auto started = Clock::now();
                plain(model.get(), p512, tokens, limit);
                normal.push_back(elapsed(started));
                started = Clock::now();
                warm.run(model.get(), p32, timed, tokens, limit, abort.cancelled);
                fast.push_back(elapsed(started));
            }
            std::sort(normal.begin(), normal.end());
            std::sort(fast.begin(), fast.end());
            std::cout << "f) x86 case=" << i << " normalMs=" << normal[1] << " fastMs=" << fast[1] << std::endl;
        }
        kept.reset();
        session.reset();
        std::cout << (failures ? "FAIL failures=" : "PASS c-e failures=") << failures << std::endl;
        return failures ? 1 : 0;
    } catch (const std::exception & error) {
        std::cerr << "FAIL " << error.what() << std::endl;
        return 1;
    }
}
