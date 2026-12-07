// Platform-independent llama.cpp wrapper used by the JNI layer and the host test.
#pragma once
#include <atomic>
#include <functional>
#include <string>
#include "llama.h"

namespace thulir {

class Engine {
public:
    ~Engine() { unload(); }
    bool load(const std::string &path, int n_ctx, int threads, const std::function<bool(float)> &progress);
    void unload();
    bool loaded() const { return ctx_ != nullptr; }
    // Returns false on failure; `out` receives UTF-8 text.
    bool generate(const std::string &prompt, const std::string &grammar, int max_tokens,
                  float temperature, std::string &out);
    void cancel() { cancelled_ = true; }

private:
    llama_model *model_ = nullptr;
    llama_context *ctx_ = nullptr;
    std::atomic<bool> cancelled_{false};
};

}  // namespace thulir
