# S25 Ultra: Faster rewrite (#79) against the normal path

2027-01-01. Samsung SM-S938U, SM8750, Android 17, charging over USB, battery 28 to 34 C, thermal status 0.
The CPU reports i8mm and no SVE.

A command-line program ran on the phone with `libllama.so` and the ggml CPU libraries taken from the
published `v1.4.14-beta.1` APK, the repository's `s1mini_fast.cpp`, and the pinned S1-mini GGUF. Texts are the
made-up ones in `tools/s1_speculation/fast_proof.cpp`. Normal means a new context, `n_ubatch` 512 and one
token per step. Order alternated, with one warm-up pair per text left out. Medians, in milliseconds:

| Words | 6 threads, run 1 (n=4) | 6 threads, run 2 (n=3) | 4 threads (n=3) |
|---|---|---|---|
| 14 | 381 → 171 | 529 → 249 | 477 → 201 |
| 39 | 1025 → 661 | 1116 → 716 | 920 → 542 |
| 104 | 1897 → 1302 | 2366 → 1656 | 3177 → 1977 |
| 290 | 6503 → 4447 | 6885 → 4737 | 8686 → 5805 |

Fast mode was quicker for every text in every session, and the last output of each mode was identical for all
four texts.

Limits: one phone, four texts, semi-formal prose only. This times cleanup with the model already loaded. It
leaves out speech recognition, model loading, the app's own service and OpenCL, and it did not measure memory.
