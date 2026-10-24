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
| Specification revision | 11 |
| Specification SHA-256 | `25b23bf8450effd9db15687781bad6b6453ef74ed8472d48c5e05711a9ed6e95` |
| Repository | `bazokhan/formscript` |
| Commit | `f2fd3ddbb4bddd81a28cbf116fe11286d111e45d` |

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
| `fixtures/manifest.json` | the revision, the specification hash, and the hash of each file |

Every file is checked against the SHA-256 the manifest carries, so a runtime cannot
quietly run against a different revision than it claims.

### Getting them

```bash
mkdir -p fixtures
base="https://raw.githubusercontent.com/bazokhan/formscript/f2fd3ddbb4bddd81a28cbf116fe11286d111e45d"
curl -fsSL "$base/fixtures/manifest.json" -o fixtures/manifest.json
curl -fsSL "$base/fixtures/conformance.json" -o fixtures/conformance.json
curl -fsSL "$base/fixtures/corpus.json" -o fixtures/corpus.json
curl -fsSL "$base/FormScript-Language-Specification.md" -o FormScript-Language-Specification.md
```

The loader looks in `fixtures/` in the working directory and falls back to a sibling
checkout at `../formscript/fixtures`. `-Dformscript.fixtures.dir=` and
`-Dformscript.spec.file=` override both.

## Running the tests

```bash
./gradlew test
```

## Where the implementation stands

| Part of the specification | State |
|---|---|
| §3 Lexical structure | done |
| §4 Grammar | done |
| §5 Type system, §8 property table | next: the symbol table and the type checker |
| §6 Evaluation | not yet |
| §9 Transaction engine | not yet |

This implementation claims no conformance level yet. It is a front end that reads the
specification's own words and refuses what the specification says it must refuse.

The suite runs the specification's rows: the parse rows of §18.1, the reject rows of
§18.2 that the front end is the component to decide, and the flagship document. The
reject rows that need the symbol table, the type checker or the cost analyser are
listed by name in `RejectRowsTest`, so what is still missing is written down rather
than hidden.

## Building

JDK 21 and the Gradle wrapper are all that is needed; the build has no dependency
beyond the Kotlin standard library and JUnit.
