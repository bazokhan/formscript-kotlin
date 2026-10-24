# FormScript in Kotlin

A second, independent implementation of the [FormScript](https://formscript.trugraph.io)
language.

The first implementation is TypeScript and lives in
[`bazokhan/formscript`](https://github.com/bazokhan/formscript). This one exists so the
language can be judged by something other than its own author: §15.4 of the
specification asks for two independent runtimes before a Level 4 claim, and this is the
second one.

## The pin

This runtime is written against one revision of the specification, and the revision is
written down rather than inferred:

| | |
|---|---|
| Specification revision | 12 |
| Specification SHA-256 | `0ceb6c2401bbaf62ad0a5f151053cd31717476c8f9971e862653bcb4d705001a` |
| Repository | `bazokhan/formscript` |
| Commit | `646c39b40bb0c91f229be59aade4f519c85c3b1f` |

The pin lives in
[`SpecPin.kt`](src/main/kotlin/io/trugraph/formscript/SpecPin.kt). The test suite checks
that the specification file on disk really is the revision that was pinned, so the two
cannot drift apart unnoticed.

## The fixtures

The rows this runtime is judged by come from the specification's repository, not from
this one:

| File | What it holds |
|---|---|
| `fixtures/conformance.json` | the rows of §18, read out of the specification itself |
| `fixtures/corpus.json` | real-world forms, and the first implementation's output for them |
| `fixtures/corpus-forms.json` | the converted forms of the corpus, and the errors the first implementation reports for them |
| `fixtures/manifest.json` | the revision, the specification hash, and the hash of each file |

The copy here was taken at the pinned commit. It is verified, not trusted: the
manifest's SHA-256 is pinned in `SpecPin.kt`, the manifest names the specification
revision and the specification file's hash, and every fixture file is checked against
the hash the manifest carries. Change one number and the suite fails.

The specification's repository is private, so the fixtures are copied here rather than
fetched by the CI. To refresh them:

```bash
commit=f2fd3ddbb4bddd81a28cbf116fe11286d111e45d
for name in manifest.json conformance.json corpus.json; do
  gh api "repos/bazokhan/formscript/contents/fixtures/$name?ref=$commit" --jq .content \
    | base64 -d > "fixtures/$name"
done
```

Then update the pin in `SpecPin.kt` — the revision, the specification hash, the
manifest hash and the commit — and the suite will say whether the copy still matches.
The `formscript` remote is already configured, so `git fetch formscript <commit> &&
git checkout FETCH_HEAD -- fixtures/` refreshes the same files.

The specification file itself is not in this repository. Where a checkout of it is
nearby, the suite checks that the file on disk really is the revision that was
pinned.

## Running the tests

```bash
./gradlew test
```

## Where the implementation stands

| Part of the specification | State |
|---|---|
| §3 Lexical structure | done |
| §4 Grammar | done |
| §5 Type system, §8 property table | the type checker, the symbol table, the property table, the bound checks, the output resolver and the cost model are in |
| §6 Evaluation | the operators, the absence rules, the comprehensions and the string, numeric, collection, presence, calendar and presentation builtins are in; the form-state builtins are not |
| §9 Transaction engine | not yet |

This implementation claims no conformance level yet. The TypeScript implementation
remains the one that is measured against the specification's rows.

The suite runs the specification's own rows:

| Rows | Result |
|---|---|
| §18.1 the parse rows | 50 of 50 parse |
| §18.2 the reject rows | 24 of 24 are decided with the exact code |
| §18.3 the evaluation rows | 32 of 32 hold |
| §18.4 the must-compile rows | 5 of 5 parse and pass analysis without an error |

No reject row is outstanding: every row of §18.2 is decided with the exact code the
specification states. `RejectRowsTest` still keeps the list of the codes this runtime
cannot decide, so a row that slips through is a failure rather than a silence.

## The corpus

The corpus is the differential instrument. `fixtures/corpus-forms.json` holds every
converted form of the corpus — the real questionnaires, as FormScript — with the
errors the first implementation reports for them. This runtime parses each of them and
runs its own analyzer over it, and the two have to reach the same verdict.

Right now they do: all 232 converted forms parse, and all 232 reach the same verdict
the first implementation reaches. That is a statement about the analyzer over real
forms, not about the engine: the transaction engine of §9 is not implemented here yet,
so the *values* of a converted form are not yet compared.

Two deviations from the specification are known and deliberate:

- The regular-expression engine is Java's `java.util.regex`, which backtracks.
  `PatternDialect` checks the dialect of Spec-6.40 — no backreferences, no lookaround —
  so the patterns this runtime accepts are the ones the specification admits, but the
  linear-time guarantee of Spec-6.39 is not yet met.
- The `pattern` constraint and the `matches` builtin share that one engine, as
  Spec-6.39 requires, rather than each having their own.

## Building

JDK 21 and the Gradle wrapper are all that is needed; the build has no dependency
beyond the Kotlin standard library and JUnit.
