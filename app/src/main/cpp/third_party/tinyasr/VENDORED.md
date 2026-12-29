# TinyASR source copy

Copied from https://github.com/dkaraush/tinyasr at commit
`c2e03f26442ab2e4b9e14c3919a85eede2f86d84` (Apache-2.0, see `LICENSE`).

It is a copy and not a submodule because upstream's repository also holds more
than 1 GB of model files. `src/` and `include/` are unchanged. `Cargo.toml`
loses only its README entries, and `Cargo.lock` was added for `--locked` builds.
