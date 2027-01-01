#pragma once

#include "llama.h"
#include <atomic>
#include <memory>
#include <string>
#include <vector>

struct S1FastResult {
    std::vector<llama_token> tokens;
    int reused = 0;
    int drafted = 0;
    int accepted = 0;
    int decode_calls = 0;
    long prefill_ms = 0;
    long decode_ms = 0;
};

// Opt-in fast cleanup: one context kept between requests, plus drafts copied from the transcript.
// Not thread safe. reset() must run before the model is freed.
class S1FastSession {
public:
    // tokens is the tokenized prompt. max_draft is the most transcript tokens checked in one decode.
    // Any throw leaves the session without a context.
    S1FastResult run(llama_model * model, const llama_context_params & params, const std::string & prompt,
                     std::vector<llama_token> tokens, int max_new_tokens, const std::atomic_bool & cancelled,
                     int max_draft = 7);
    void reset() { context_.reset(); cached_.clear(); }

private:
    struct Free { void operator()(llama_context * ctx) const { llama_free(ctx); } };
    std::unique_ptr<llama_context, Free> context_;
    std::vector<llama_token> cached_;
    uint32_t n_ctx_ = 0;
    int n_threads_ = 0;
};
