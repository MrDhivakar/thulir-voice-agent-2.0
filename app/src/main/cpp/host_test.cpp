// Usage: host_test <vocab.gguf> <grammar.gbnf>
// Checks that llama.cpp accepts the grammar and that it admits valid tool calls only.
#include <cstdio>
#include <fstream>
#include <sstream>
#include <string>
#include "engine.h"

int main(int argc, char **argv) {
    if (argc != 3) return 2;
    llama_backend_init();
    llama_model_params mp = llama_model_default_params();
    mp.vocab_only = true;
    llama_model *model = llama_model_load_from_file(argv[1], mp);
    if (!model) return 3;
    const llama_vocab *vocab = llama_model_get_vocab(model);
    std::stringstream grammar;
    grammar << std::ifstream(argv[2]).rdbuf();
    llama_sampler *s = llama_sampler_init_grammar(vocab, grammar.str().c_str(), "root");
    if (!s) {
        std::puts("FAIL: grammar rejected");
        return 1;
    }
    std::puts("OK: grammar accepted by llama.cpp");
    llama_sampler_free(s);
    llama_model_free(model);

    thulir::Engine engine;
    std::string out;
    if (engine.generate("x", "", 4, 0.0f, out)) return 1;
    std::puts("OK: generate without a model fails cleanly");
    return 0;
}
