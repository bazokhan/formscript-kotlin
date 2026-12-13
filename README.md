# FormScript in Kotlin

A second, independent implementation of the [FormScript](https://formscript.trugraph.io)
language.

The first implementation is TypeScript and lives in
[`bazokhan/formscript`](https://github.com/bazokhan/formscript). This one exists so the
language can be judged by something other than its own author: Spec-15.6 of the
specification asks for two independent runtimes before a Level 4 claim, and this is the
second one.

## The pin

This runtime is written against one revision of the specification, and the revision is
written down rather than inferred:

| | |
|---|---|
| Specification revision | 29 |
| Specification SHA-256 | `dd01ba38c07e63ffc268791556e24807625081289b3cff61a7d6885dae6423dd` |
| Repository | `bazokhan/formscript` |
| Commit | `8722356044ea56c8ea4f7352523c30d957f5beab` |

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
| `fixtures/spec-oracle.json` | the answers the specification gives for a few forms, written out from the specification itself |
| `fixtures/manifest.json` | the revision, the specification hash, and the hash of each file |

The copy here was taken at the pinned commit. It is verified, not trusted: the
manifest's SHA-256 is pinned in `SpecPin.kt`, the manifest names the specification
revision and the specification file's hash, and every fixture file is checked against
the hash the manifest carries. Change one number and the suite fails.

The oracle carries the revision of the specification it was written against, and
the suite checks that it is the revision the fixtures were taken from — so the
oracle cannot quietly fall behind the pin.

The specification's repository is private, so the fixtures are copied here rather than
fetched by the CI. To refresh them:

```bash
commit=8722356044ea56c8ea4f7352523c30d957f5beab
for name in manifest.json conformance.json corpus.json corpus-forms.json spec-oracle.json; do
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
| §6 Evaluation | the operators, the absence rules, the comprehensions and the string, numeric, collection, presence, calendar and presentation builtins are in; the form-state builtins are in |
| §9 Transaction engine | in: the eight steps of the transaction, the repeats, the relations, the dependency graph, and the validity judgement of §10 |
| §10 Validation model | in: the constraints, the validity of a field and of the form, the first failing field, `$form.valid`, and the severity of a constraint — a `warning` is reported and does not stop the form |
| §4.26 Choice sets | in: the declared options of a field, the options a source yields, the pending state of an unresolved source, and `E-TYPE-04` for a value outside the enum |
| §6.3 Status namespaces | in: `$source.status` and `$action.status`, read from the host |
| §8.10 Snapshots | in: the export of every field, relation and repeat, and the restore, which is a transaction |
| §6.56 Type names | in: the nine names `typeOf` returns, and the error value propagated rather than named |
| §11 Actions, sources, the boundary | **not implemented**: this runtime has no action or source execution, so there is no request here, no submission identity on the wire and no version precondition. The boundary is the TypeScript runtime's (`packages/formscript-runtime` there), and the offline queue of §11.3 is not here either |
| §9.16 the transaction journal | not implemented yet: the transaction engine is here, and the journal is the next thing built on it |

This implementation claims no conformance level of its own. The TypeScript
implementation declares level 4 with the platforms `node` and `jvm`, and this
runtime is the `jvm` of that declaration: the comparison that backs the claim
runs here, against the corpus the other implementation publishes.

What that claim covers is the data plane: field values, validity states,
validation error codes and output documents (Spec-15.6). It does not cover the
boundary of §11, and it never did: a submission identity, a version precondition
or a queued replay is a property of a runtime that sends requests, and this one
does not. A reader should not infer from this repository that it does.

The suite runs the specification's own rows:

| Rows | Result |
|---|---|
| §18.1 the parse rows | 50 of 50 parse |
| §18.2 the reject rows | 24 of 24 are decided with the exact code |
| §18.3 the evaluation rows | 32 of 32 hold |
| §18.4 the must-compile rows | 5 of 5 parse and pass analysis without an error |
| §18.7 the multi-document rows | 15 of 15 hold, against the same documents |

No reject row is outstanding: every row of §18.2 is decided with the exact code the
specification states. `RejectRowsTest` still keeps the list of the codes this runtime
cannot decide, so a row that slips through is a failure rather than a silence.

## The corpus

The corpus is the differential instrument. `fixtures/corpus-forms.json` holds every
converted form of the corpus — the real questionnaires, as FormScript — with the
errors the first implementation reports for them. This runtime parses each of them and
runs its own analyzer over it, and the two have to reach the same verdict.

`fixtures/corpus.json` holds what the first implementation produced for them: the
output document of each form, and the **validity judgement** of every field beside
it — valid, invalid, pending or not applicable, and which constraint failed where
one did. That is the fourth thing Spec-15.6 names, and until it was carried here
nothing compared it.

Right now they do: all 232 converted forms parse, all 232 reach the same verdict
the first implementation reaches, and the two engines agree about the value of every
one of them — in the empty run and in the filled run, where every field has an
answer, and about the validity state of every field in both runs. That is a
statement about the language, not about the analyzer: the two runtimes compute the
same output document, and reach the same judgement, for the same form.

Two things are worth knowing about:

- The regular-expression engine is the one of this repository: a Thompson NFA with
  linear-time matching, as Spec-6.39 asks. Its property classes are the ones of the
  platform, so their Unicode version is the version the JDK carries (15.0 on JDK 21)
  and not the 16.0 the profile pins (Spec-5.39); a runtime that implements another
  version MUST ship the pinned tables or declare that it cannot support the profile.
- The `matches` builtin and the `pattern` constraint share that one engine, as
  Spec-6.39 requires, rather than each having their own.

## Building

JDK 21 and the Gradle wrapper are all that is needed; the build has no dependency
beyond the Kotlin standard library and JUnit.

## Licence

Copyright (C) 2026 Mohamed Elbaz. This program is free software, licensed under the
[GNU Affero General Public License, version 3](LICENSE) (AGPL-3.0-only).

The files in `fixtures/` are copied from [`bazokhan/formscript`](https://github.com/bazokhan/formscript). The
converted forms inside them come from third-party sources and keep the licences of those
sources. Their licences, copyright holders and pinned commits are listed in that
repository's [`LICENSING.md`](https://github.com/bazokhan/formscript/blob/master/LICENSING.md)
and [`THIRD_PARTY_NOTICES.md`](https://github.com/bazokhan/formscript/blob/master/THIRD_PARTY_NOTICES.md).
