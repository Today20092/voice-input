# Harper upstream review — 2026-12-31

**Research date:** 2026-12-31  
**Scope:** upstream `Automattic/harper` compared with the pinned `harper-core` 2.11.0 integration in `app/src/main/rust/harper_android/`. No app code or Cargo files were changed.

## Bottom line

**Updated decision (same day):** after this review, the owner chose to upgrade to v3.5.0 anyway, mainly for its smaller curated-dictionary memory footprint and the wrapper cache added alongside it. The pre-upgrade recommendation was **stay on 2.11.0 for now**; the analysis below is kept as the record of that decision. The five rules we enable have not changed behaviorally except for `SentenceCapitalization` through upstream's 3.0.0 dictionary case-sensitivity change, and none of the open rule-specific false-positive issues were fixed. Upstream has moved quickly (8 GitHub releases and 450 commits since 2.11.0), the newest release is only two days old, and the newest crates.io publication is still 3.2.0.

If we do upgrade later, the target is **v3.5.0** (or the next crates.io release at or above it), mainly for its halved curated-dictionary memory footprint. The existing wrapper compiles and its 9 tests pass unchanged against v3.5.0, so the upgrade is technically low-effort; the risk is behavioral drift from dictionary and tokenizer changes, not API breakage.

## 1. Pinned vs latest

| Item | Version | Date | Source |
|---|---|---|---|
| Pinned commit | `c821f511f83c24401993e207f7e5cdb51ae872e6` ("Release 2.11.0") | 2026-09-16 21:16 UTC | [commit](https://github.com/Automattic/harper/commit/c821f511f83c24401993e207f7e5cdb51ae872e6) |
| Pinned release / crate | 2.11.0 | GitHub release 2026-09-16; crates.io 2026-09-16 21:44 UTC | [v2.11.0](https://github.com/Automattic/harper/releases/tag/v2.11.0), [crates.io](https://crates.io/crates/harper-core/2.11.0) |
| Latest GitHub release | **v3.5.0** (tag commit `73b3e753ac7ed448882c76867b977919943399f4`) | 2026-12-29 23:40 UTC | [v3.5.0](https://github.com/Automattic/harper/releases/tag/v3.5.0) |
| Latest crates.io `harper-core` | **3.2.0** | 2026-11-13 20:57 UTC | [crates.io](https://crates.io/crates/harper-core/3.2.0) |

- **GitHub releases since 2.11.0:** 8 (v2.12.0, v2.13.0, v3.0.0, v3.1.0, v3.2.0, v3.3.0, v3.4.0, v3.5.0). The [compare](https://github.com/Automattic/harper/compare/c821f511f83c24401993e207f7e5cdb51ae872e6...v3.5.0) reports **450 commits**.
- **crates.io publishes since 2.11.0:** 3 (2.13.0, 3.0.0, 3.2.0). `2.12.0`, `3.1.0`, `3.3.0`, `3.4.0`, and `3.5.0` were not published to crates.io as of 2026-12-31. A crates.io pin therefore cannot reach the latest release.
- **Source size:** crates.io archive grew from 1,852,829 bytes (2.11.0) to 1,922,405 bytes (3.2.0), about 3.8%, with 100,719 Rust code lines vs 94,720. This is source-package size, not Android binary size.

## 2. Changes since the pinned revision

### The five enabled rules

Diffing the rule source files from 2.11.0 to v3.5.0:

- `Spaces`, `NoFrenchSpaces`, `CommaFixes`, `CapitalizePersonalPronouns`: **behavioral code unchanged**; diffs are test-helper renames only. Priorities are unchanged (`Spaces` 15/63, `NoFrenchSpaces` 15, `CommaFixes` 32, `CapitalizePersonalPronouns` 31).
- `SentenceCapitalization`: one semantic change from [PR #2630](https://github.com/Automattic/harper/pull/2630) (merged 2026-10-21, shipped in 3.0.0). It now iterates `Dictionary::get_correct_capitalizations_of()` instead of the old single `get_correct_capitalization_of()`, and skips the sentence if any canonical form is a proper noun or contains internal uppercase. Its priority remains 31.
- No PR mentioning `SentenceCapitalization` or `CommaFixes` was merged after 2026-09-16 according to GitHub search; the only merged PR found for `QuoteSpacing` was #3724.

### Relevant rule additions and changes (mostly outside our allowlist)

- **Spacing/punctuation:** [PR #3724](https://github.com/Automattic/harper/pull/3724) (v2.12.0) added two suggestions to `QuoteSpacing` (space before or after a quote). It is not in `RULES`, and our `safe_edit` rejects lints with more than one suggestion anyway. [PR #4976](https://github.com/Automattic/harper/pull/4976) joins `when ever` → `whenever`; [PR #4900](https://github.com/Automattic/harper/pull/4900) fixes `MergeWords` with apostrophes; [PR #5347](https://github.com/Automattic/harper/pull/5347) stops `DisjointPrefixes` joining `out right` → `outright`. These are separate rules, disabled by our allowlist.
- **Capitalization/spelling:** [PR #4890](https://github.com/Automattic/harper/pull/4890) changed `OrthographicConsistency` for accidentally held Shift; [PR #5026](https://github.com/Automattic/harper/pull/5026) added `PreferIse`/`PreferIze` for British/Australian/Indian English only (no effect in American English); [PR #4818](https://github.com/Automattic/harper/pull/4818) and [PR #4916](https://github.com/Automattic/harper/pull/4916) fixed British/American spelling coverage. [PR #4889](https://github.com/Automattic/harper/pull/4889) added context ranking to spellchecking, behind the new `context-ranking` feature (off for us).
- **Dictionary/grammar expansion:** hundreds of phrase corrections were added; many are unsuitable for conservative dictation (for example [PR #4350](https://github.com/Automattic/harper/pull/4350) `gonna/gotta/wanna`, and [PR #4771](https://github.com/Automattic/harper/pull/4771) `Ime` → `input method editor`). They stay off because we disable all rules and re-enable only `RULES`. A new confusables config group ([PR #4755](https://github.com/Automattic/harper/pull/4755)) is UI grouping only.
- **Shared behavior changes that can affect our rules indirectly:** dictionary case sensitivity ([PR #2630](https://github.com/Automattic/harper/pull/2630)); curated dictionary growth from 54,796 to 55,189 source lines; tokenizer fix for non-ASCII Latin letters after `s` ([PR #4881](https://github.com/Automattic/harper/pull/4881)); number-lexer performance fix ([PR #5078](https://github.com/Automattic/harper/pull/5078)); and the shared curated dictionary in `FstDictionary` ([PR #5170](https://github.com/Automattic/harper/pull/5170), v3.5.0).

### API impact on our `lib.rs`

**No source changes are required by v3.5.0.** I checked every API used by `lib.rs` against the v3.5.0 source and compiled a throwaway copy of the wrapper pointed at the v3.5.0 source with `default-features = false`. With Rust 1.101.0, `cargo check --tests` exited 0 (one pre-existing test-only unused-import warning) and all **9 unit tests passed** unchanged. Scratch build output was removed afterward.

Symbols checked in 2.11.0, 3.2.0, and 3.5.0:

- `LintGroup::new_curated_empty_config(Arc<impl Dictionary + 'static>, Dialect)` — same.
- `LintGroup.config` (`FlatConfig`; the doc comment already says "Previously named `LintGroupConfig`" in 2.11.0), `set_rule_enabled`, `set_all_rules_to`, `contains_key` — same.
- `Document::new_plain_english`, `FstDictionary::curated`, `MutableDictionary::new`, `append_word_str`, `MergedDictionary::new`, `add_dictionary`, `organized_lints`, `Lint.span/suggestions/priority`, `Suggestion::apply`, `Dialect::American`, `DictWordMetadata::default` — same.
- **Breaking API from 3.0.0:** [PR #2630](https://github.com/Automattic/harper/pull/2630) replaced `WordId` with `CanonicalWordId`/`CaseFoldedWordId`, changed `DictWordMetadata.derived_from` to `DerivedFrom`, and added `Dictionary::get_word_metadata_exact` and `get_correct_capitalizations_of`. We do not name `WordId` or construct metadata fields, so this does not break us.
- **New in v3.5.0:** `FstDictionary::from_shared(Arc<MutableDictionary>)` and a public `PooledLinter` (it was `pub(crate)` in 2.11.0 and 3.2.0).

### Features, toolchain, Android, binary size

- **Default features:** 2.11.0 and 3.2.0: `default = ["thesaurus", "concurrent"]`; v3.5.0: `default = ["thesaurus", "concurrent", "context-ranking"]`. Because our manifest uses `default-features = false`, none are enabled; `cargo tree` on v3.5.0 confirms no `harper-context-ranker` or `harper-thesaurus`. Note that the v3.5.0 `harper-core/README.md` still says `concurrent` is disabled by default, which contradicts `Cargo.toml`; trust the manifest.
- **`concurrent` off matters for caching:** without it, `Lrc` is `Rc` and `LSend` is a blanket trait with no `Send + Sync` bound, so `LintGroup` is not `Send/Sync`.
- **Toolchain/MSRV:** edition 2024, no `rust-version` in `harper-core/Cargo.toml`; v3.5.0's Rust 1.101.0 Clippy fix ([PR #5348](https://github.com/Automattic/harper/pull/5348)) and our successful compile show compatibility with our pinned Rust 1.101.0. Workspace `rust-toolchain.toml` in v3.5.0 says `stable`, not 1.101.0; our own crate still pins 1.101.0.
- **Android / aarch64-linux-android:** no upstream Android target CI, build artifact, or Android embedding documentation was found. Mobile support is an open request ([issue #2316](https://github.com/Automattic/harper/issues/2316)); the closed Android-app request was marked not planned (#1790). Official Android use is via the Obsidian plugin, which has open Android bugs (#4683, #2847, #3540, #4011).
- **Binary/APK size:** not measured. The new `context-ranking` feature is off for us and its optional ranker dependency is not built. `burn` already appears in the 2.11.0 lockfile via `harper-pos-utils`/`harper-brill`, so it is not a new v3.5.0 surprise.

## 3. Known issues on our rules and mobile

GitHub issue searches on 2026-12-31:

- **`SentenceCapitalization` open false positives:** [#2383](https://github.com/Automattic/harper/issues/2383) (sentence in brackets, `(Well, food is nice.)`), [#3180](https://github.com/Automattic/harper/issues/3180) (`incl. public` → `incl. Public`), [#3961](https://github.com/Automattic/harper/issues/3961) (text after comma in JSDoc/Markdown), plus Markdown/TeX false positives #3076, #3224, #4825. These remain open and are not fixed by the upgrade.
- **`CommaFixes`:** only open issue is enhancement [#3559](https://github.com/Automattic/harper/issues/3559) (missing space outside parentheses / extra space inside); old bugs #2389 and #2233 were closed before 2.11.0.
- **`CapitalizePersonalPronouns` / `NoFrenchSpaces`:** no open issues found in issue search. The closed LaTeX `NoFrenchSpaces`/`Spaces` false positive is #2901 (closed April 2026, before the pin).
- **`Spaces`:** [#1497](https://github.com/Automattic/harper/issues/1497) (user wants two spaces after sentences; `Spaces` collapses them) is an open enhancement, not a bug for our policy (our tests intentionally collapse double spaces). [#3863](https://github.com/Automattic/harper/issues/3863) says U+00A0 is not lexed as whitespace, causing false negatives in multi-token rules; still open. [#4012](https://github.com/Automattic/harper/issues/4012) is a general code-block false-positive report.
- **Memory/performance issues:** [#5022](https://github.com/Automattic/harper/issues/5022) (spellcheck retains per-thread distance-4 automaton, reported 64 MB) and [#2364](https://github.com/Automattic/harper/issues/2364) (sentence-based expr linters lack chunk cache) remain open. We do not enable spellcheck; #2364 is an upstream design limitation, not a regression.
- **Android/mobile:** [#2316](https://github.com/Automattic/harper/issues/2316) "Support Desktop OS/Mobile OS/Safari" open and recently updated (2026-12-28); [#1790](https://github.com/Automattic/harper/issues/1790) closed as not planned; [#4683](https://github.com/Automattic/harper/issues/4683), [#2847](https://github.com/Automattic/harper/issues/2847), [#3540](https://github.com/Automattic/harper/issues/3540), [#4011](https://github.com/Automattic/harper/issues/4011), and [#5124](https://github.com/Automattic/harper/issues/5124) are open Obsidian-on-Android/plugin issues.

## 4. Licensing, notices, and integration patterns

- **License unchanged:** [LICENSE](https://github.com/Automattic/harper/blob/v3.5.0/LICENSE) is still Apache-2.0; `harper-core/Cargo.toml` and new crates (`harper-context-ranker`, `harper-dictionary-wordlist`) declare Apache-2.0. `dictionary.dict` and `annotations.json` are still inside the `harper-core` crate archive; no separate dictionary-data license or NOTICE was found in the repo or crate. Existing attribution/notice handling remains valid.
- **New notice only if context ranking is enabled:** `harper-context-ranker/data/NOTICE` says its model files were built from The Common Pile v0.1 and include Open Parliament Licence v3.0 material. With `default-features = false` and no `context-ranking`, that crate is not compiled or bundled, so this notice should not be needed. Do not enable that feature without adding the notice.
- **If upgrading, sync notices/version metadata:** `Cargo.lock` changes (for example `indexmap` added to `harper-core` in 3.2.0 and dependency version bumps). Re-run `python3 tools/harper_notices.py` and update `docs/third-party/Harper-NOTICE.md`, the hardcoded `harperVersion = "2.11.0"` in `app/src/main/java/org/futo/voiceinput/diagnostics/AppDiagnostics.kt`, and the "Harper 2.11.0" comment in `app/src/main/cpp/CMakeLists.txt`.
- **Integration patterns worth borrowing:**
  - `harper-ls` keeps a `DocumentState` with a `LintGroup` and merged dictionaries, rebuilding the linter only when the dictionary or config changes ([document_state.rs](https://github.com/Automattic/harper/blob/v3.5.0/harper-ls/src/document_state.rs), [backend.rs](https://github.com/Automattic/harper/blob/v3.5.0/harper-ls/src/backend.rs)).
  - Harper Desktop creates one linter at startup and rebuilds only on config/dictionary changes ([main.rs](https://github.com/Automattic/harper/blob/v3.5.0/harper-desktop/src-tauri/src/main.rs), [config/mod.rs](https://github.com/Automattic/harper/blob/v3.5.0/harper-desktop/src-tauri/src/config/mod.rs)).
  - The Chrome extension, Obsidian plugin, and WordPress plugin keep a long-lived linter, import dictionary words once, set a `FlatConfig`, and only re-lint when inputs change. Chrome additionally caches lint results in an LRU keyed by text, domain, and options ([ProtocolClient.ts](https://github.com/Automattic/harper/blob/v3.5.0/packages/chrome-plugin/src/ProtocolClient.ts)). There is no Microsoft Word integration in the repo; the Office-style package is `packages/wordpress-plugin`.

## 5. Reusing dictionaries and linters across calls

- **`FstDictionary::curated()` is already process-cached** in 2.11.0, 3.2.0, and 3.5.0 via a `static LazyLock<Arc<FstDictionary>>`. Repeated calls are cheap `Arc` clones; the curated dictionary is not rebuilt per call. The first call pays the one-time initialization.
- **2.11.0 and 3.2.0 keep two resident copies of the curated dictionary.** [PR #5170](https://github.com/Automattic/harper/pull/5170) (merged 2026-12-09, v3.5.0) makes `FstDictionary::curated()` share the `MutableDictionary` via `from_shared`. Upstream's Linux release measurement reports build time 0.23–0.25 s → 0.18–0.19 s and `VmRSS` 106–108 MB → 56–57 MB. These are desktop/server numbers from the PR, not Android measurements; the direction is relevant on Android.
- **Our wrapper rebuilds the personal dictionary and `LintGroup` on every `clean()` call.** Constructing `MutableDictionary` + `MergedDictionary` is small, but `LintGroup::new_curated_empty_config` constructs all curated linters (more in 3.5 than 2.11), then clears config; `set_all_rules_to(Some(false))` iterates every rule. Upstream [PR #3904](https://github.com/Automattic/harper/pull/3904) states linters are assumed to be constructed once per session and reused, and added `PooledLinter` because construction cost is significant.
- **No new high-level cached/concurrent linter API.** `PooledLinter` is public in v3.5.0 and wraps a constructor in a small pool when `concurrent` is enabled, but it is a pool of independent linters, not a cache keyed by personal dictionary, and it is not public in 2.11.0/3.2.0. `LintGroup` still takes `&mut self` for its internal chunk caches.
- **Practical wrapper improvement (independent of an upgrade):** cache one engine (merged dictionary + configured `LintGroup`) keyed by the vocabulary string, rebuilding only when vocabulary changes. With our current `default-features = false` (`concurrent` off), `LintGroup` is not `Send/Sync`, so either put the cache in a `thread_local! { RefCell<...> }` or enable `concurrent` and use a `Mutex`. Benchmark cold/warm behavior on Android before committing either approach.

## 6. Recommendation

*Superseded by the decision at the top of this note; kept as the pre-upgrade recommendation.*

**Stay on 2.11.0 for now; do not bump the dependency in this cycle.** The upgrade does not fix any open issue in our five rules, adds behavioral surface from the 3.0.0 case-sensitivity/dictionary work, and the newest release (v3.5.0) is two days old with no crates.io publication or Android evidence. Current production diagnostics show a median 25 ms Harper time (maximum 1,029 ms) on one device, so there is no demonstrated urgency ([release note](docs/releases/v1.4.4.md)).

**Recommended follow-ups, in order:**

1. Keep 2.11.0 pinned. If runtime cost is a concern, make the wrapper cache the linter/dictionary across calls (thread-local, or enable `concurrent` and use a `Mutex`), which is a separate measurable change.
2. Plan the next upgrade to **v3.5.0 or the next crates.io release at or above it** once it has soaked. That release family includes the memory-sharing fix (#5170) and shared lexer fixes. No `lib.rs` API changes are expected (compile and 9 tests passed unchanged on v3.5.0 against host Rust 1.101.0), so expected upgrade edits are the manifest pin/tag, `Cargo.lock`, notices, `Harper-NOTICE.md`, the hardcoded version in `AppDiagnostics.kt`, and the CMake comment.
3. Gate any upgrade on the existing Rust tests, a fixed transcript corpus snapshot (especially `SentenceCapitalization` cases and personal-vocabulary words), and an arm64 Android release build/latency/memory check. Do not enable `context-ranking` without adding its data notice.

**Risks:** the `SentenceCapitalization` dictionary/case-sensitivity change and curated dictionary additions can alter edits on inputs not covered by the 9 unit tests; open `SentenceCapitalization` false positives (#2383, #3180, #3961) remain; NBSP remains a false-negative rather than false-positive; and no upstream Android/aarch64 CI or device benchmark exists.

## Sources

- Releases: https://github.com/Automattic/harper/releases and per-tag pages v2.11.0 through v3.5.0
- Compare: https://github.com/Automattic/harper/compare/c821f511f83c24401993e207f7e5cdb51ae872e6...v3.5.0
- crates.io versions: https://crates.io/api/v1/crates/harper-core/versions
- Rule source diffs: `harper-core/src/linting/{spaces,no_french_spaces,comma_fixes,capitalize_personal_pronouns,sentence_capitalization,quote_spacing}.rs` at v2.11.0 and v3.5.0
- Dictionaries and metadata: `harper-core/dictionary.dict`, `annotations.json`, `rust-toolchain.toml`, `LICENSE`, `harper-core/Cargo.toml` at v3.5.0
- PRs: #2630, #3724, #3904, #4350, #4771, #4818, #4881, #4889, #4890, #4900, #4916, #4976, #5026, #5078, #5170, #5347, #5348
- Issues: #1497, #1790, #2316, #2364, #2383, #3180, #3559, #3863, #3961, #4683, #5022, #5124
