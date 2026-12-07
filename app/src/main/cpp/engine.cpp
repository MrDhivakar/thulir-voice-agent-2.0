#include "engine.h"
#include <algorithm>
#include <vector>

namespace thulir {

static bool on_progress(float p, void *data) {
    return (*static_cast<const std::function<bool(float)> *>(data))(p);
}

bool Engine::load(const std::string &path, int n_ctx, int threads,
                  const std::function<bool(float)> &progress) {
    unload();
    llama_backend_init();

    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    mp.progress_callback = on_progress;
    mp.progress_callback_user_data = const_cast<std::function<bool(float)> *>(&progress);
    model_ = llama_model_load_from_file(path.c_str(), mp);
    if (!model_) return false;

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = n_ctx;
    cp.n_batch = 256;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    ctx_ = llama_init_from_model(model_, cp);
    if (!ctx_) {
        unload();
        return false;
    }
    return true;
}

void Engine::unload() {
    if (ctx_) llama_free(ctx_);
    if (model_) llama_model_free(model_);
    ctx_ = nullptr;
    model_ = nullptr;
}

bool Engine::generate(const std::string &prompt, const std::string &grammar, int max_tokens,
                      float temperature, std::string &out) {
    if (!ctx_) return false;
    cancelled_ = false;
    out.clear();
    const llama_vocab *vocab = llama_model_get_vocab(model_);

    const int needed = -llama_tokenize(vocab, prompt.data(), (int) prompt.size(), nullptr, 0, true, true);
    if (needed <= 0) return false;
    std::vector<llama_token> tokens(needed);
    if (llama_tokenize(vocab, prompt.data(), (int) prompt.size(), tokens.data(), needed, true, true) < 0) return false;
    const int n_ctx = (int) llama_n_ctx(ctx_);
    if (needed + 16 >= n_ctx) return false;
    max_tokens = std::min(max_tokens, n_ctx - needed - 1);

    llama_memory_clear(llama_get_memory(ctx_), true);

    llama_sampler *sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (!grammar.empty()) {
        llama_sampler *g = llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
        if (!g) {
            llama_sampler_free(sampler);
            return false;
        }
        llama_sampler_chain_add(sampler, g);
    }
    if (temperature <= 0.0f) {
        llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.9f, 1));
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    bool ok = true;
    for (int i = 0; i < needed && ok && !cancelled_; i += 256) {
        ok = llama_decode(ctx_, llama_batch_get_one(tokens.data() + i, std::min(256, needed - i))) == 0;
    }

    for (int i = 0; ok && i < max_tokens && !cancelled_; i++) {
        llama_token token = llama_sampler_sample(sampler, ctx_, -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        char piece[256];
        const int n = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
        if (n > 0) out.append(piece, n);
        ok = llama_decode(ctx_, llama_batch_get_one(&token, 1)) == 0;
    }
    llama_sampler_free(sampler);
    return ok;
}

}  // namespace thulir
