# SysML/KerML Resolver Design: Port the Pilot Implementation's Semantics

**Status:** draft, 2026-12-26. Phase 0 is done, except one model fix (`GumboC`). Phase 1 is done: HAMR loads
KerML and SysML files as the pilot does before resolving, checked against the pilot (phase 1 plan). Phase 2 is
done, its lexer fix released in `hamr-sysml-parser` 4.20261225.b6b9667 (phase 2 plan, "Phase 2 status"). Phase 3
has begun: the old front end's results are captured as the oracle the new one must reproduce, and the new front end
(`hamr-sysml-air`) can be selected (`HAMR_SYSML_FRONTEND=new`); it loads, resolves and reports unresolved names as
the pilot does, with the pilot's standard library embedded, but translates nothing to AIR yet. The design was
revised after Codex reviews. Decided so far:

- Base the resolver on the pilot implementation, and support KerML files.
- Port the pilot's resolution code to Slang (option B), rather than calling its Java code.
- The port is a fresh start: it need not reuse `hamr/sysml`'s AST, data structures or passes.
- A model that the pilot rejects is invalid and gets fixed. HAMR does not add exceptions for it. The
  fixes needed are listed under "Model fixes needed".
- Start from pilot release **2026-10**.
- The new front end parses and resolves everything the pilot does, not only AADL models, and the
  pilot's tests are ported to check it.
- The ported files are public and open source, under the pilot's license, EPL-2.0 (D9).
- AADL models are written in SysML v2 with the AADL libraries, as today. Users can write KerML files
  that those models use, for example to declare a data type (D10).
- GUMBO stays embedded in `language "GUMBO"` blocks for this port (phase 3 as planned). Later, GUMBO
  will be written natively in SysML, and the embedded form will remain supported as a deprecated
  feature (D8).
- Results found while part of the model is skipped are handled as the pilot handles them, with its link
  states and cache invalidations, not recomputed (D2). Phase 2 is checked per order of the files against the
  pilot in the same order, and any order dependence of the pilot is recorded.

Everything marked *proposed* is open for review.

## Goal

Replace HAMR's hand-written SysML v2 resolver (`hamr/sysml/stipe`) with one based on the OMG
[SysML v2 Pilot Implementation](https://github.com/Systems-Modeling/SysML-v2-Pilot-Implementation)
("the pilot"), so that:

1. it parses, resolves and validates any KerML or SysML model the way the pilot does, including the
   standard library as published;
2. a model is valid for HAMR only if it is valid for the pilot;
3. models that use the AADL libraries are translated to AIR as today, and valid models produce the same
   AIR, except where a change is intended and listed here.

Parsing, resolving and validating therefore know nothing about AADL. Only the translation to AIR (D5)
does. A model without AADL components can be checked but has nothing to translate, which is not an
error (today it is: "no system roots").

**Principle.** Do what the pilot does, in Slang: parse and resolve the standard KerML and SysML library
files, and let those files say what things mean. HAMR does not hard-code what the library declares,
such as operators, base types, or what a part or port is. SysML and KerML files written by users go
through the same code as the library.

What a name means then comes from three places:

| Source | Provides | Example |
|---|---|---|
| The library files | declarations, and definitions where they have a body | `'!='` is `not (x == y)` |
| The pilot's rules, ported (D3) | how names resolve, and what is implied | an untyped `part` subsets `Parts::parts` |
| The pilot's evaluator, ported as needed (D8) | operators that the library only declares | `+`, `implies` |

Not in scope: a new parser (the ANTLR grammars are already generated from the pilot's, F3),
executing models (evaluating the expressions that resolution and constants need is in scope, D8),
the pilot's diagrams, notebooks and editor support, and changes to GUMBO or to AIR itself.

## Findings

### F1. How the current resolver works

`FrontEnd.scala` runs these passes over the user's files plus a bundled mock library:

| Pass | File | What it does |
|---|---|---|
| Parse, build AST | `SysMLParser_Ext`, `SysMLAstBuilder` | `SysmlAst.TopUnit` per file, in parallel |
| Declare | `GlobalDeclarationResolver` | fills a name map and a type map, keyed by qualified name |
| Hierarchy | `TypeHierarchy.build` | resolves definitions' parents into a poset |
| Outline | `TypeOutliner` | types usages, copies inherited members |
| Check | `TypeChecker` | redefinitions, connections, allocations, expressions |
| Instantiate | `Instantiate` | builds AIR from the type hierarchy |

This is the structure of Slang's type checker. It suits a language with separate name and type
namespaces and definitions that own their members. KerML is different: types and features share one
namespace, everything is a membership in a namespace, and inheritance, redefinition and implied
specialization all contribute names.

### F2. The current resolver gives wrong answers, not only missing ones

Each probe is a file of a few lines, run with `sireum hamr sysml tipe` (jar of 2026-12-11) and with
the pilot (release 2026-10, headless). "Accepts" means no resolution error; the current tool then
stops with "no system roots", which is expected for these files.

| Probe | Current HAMR | Pilot |
|---|---|---|
| A nearer declaration and an outer one have the same name | **binds to the outer one** | binds to the nearer one |
| `A::X`, where a nested package `A` shadows an outer `A` that has `X` | **accepts** | error |
| `Q::Z`, or `import Q::*` then `Z`, where `Z` is `private` in `Q` | **accepts** | error |
| `alias Short for Long` | error: type not found | accepts |
| Short name, `part def <L> Long` | error: type not found | accepts |
| `import Q::**` | **crashes** (`halt`) | accepts |
| `import all Q::*` | **crashes** (`halt`) | accepts |
| Untyped usage, `part t;` | error: must be typed | accepts (implied type) |
| A part typed by an enumeration | **crashes** (`None.get`) in the probe, though HAMR's own models do this | error |

The first row is the most serious, because the tool can silently use the wrong type. The cause is
the lookup order in `Scope.Global` (`symbol/Info.scala:106`, `:197`): it looks the name up in the
*global* map first, and only then in the enclosing scopes and imports. The pilot's order is the
reverse (F4). Visibility is read only when following re-exported imports (`Info.scala:139`).

### F3. KerML: the parser is ready, nothing after it is

- `hamr-sysml-parser` generates both `SysMLv2.g4` and `KerMLv2.g4` from the pilot's Xtext grammars
  (tag 2026-04), and `SysMLParser_Ext.parseSK` has a KerML branch. `TestParser` runs it on every
  `.kerml` file in the test resources, including the pilot's examples.
- The current parser reads the whole 2026-10 standard library, all 94 files, without errors. Of the
  pilot's 745 test and example files, 19 give parse errors: 4 are tests that expect errors, 3 are in
  the pilot's own `failing` folder, and the other 12 come from the grammar changes since 2026-04. With
  the parser regenerated from 2026-10 (phase 0), those 12 parse, and only the first 7 give errors.
- `SysMLAstBuilder.build` then warns "Need to handle kerml" and returns nothing (line 31), and
  `SysmlAst` has no nodes for KerML's own elements (`classifier`, `datatype`, `feature`, `assoc`,
  `behavior`, `function`, and so on).
- File discovery looks only for `.sysml`: `HAMR.scala:161,655,664`, `AnalysisService.scala:879`.
- Two fixes to today's parser came out of phase 1's first step: it predicts with ANTLR's SLL mode first
  and LL only after a syntax error, which parses the standard library about ten times faster, and it
  reports lexer errors (an invalid character was printed and skipped, and the model accepted).

Because of this, HAMR cannot load the standard library. It uses a mock instead
(`library/mock.sysml.library`; the 12 `.sysml` files in it, 260 lines) in which the KerML packages are
rewritten as SysML. The real library in the pilot repository has 36 `.kerml` and 58 `.sysml` files, about 28,600
lines.

### F4. What the pilot's resolver consists of

| Part | Where | Lines |
|---|---|---|
| Name lookup | `KerMLScope`, `KerMLScopeProvider`, `KerMLGlobalScope` (Xtend) | 810 |
| Inheritance, redefinition, caching | `TypeAdapter`, `NamespaceAdapter`, `FeatureAdapter`, `TypeUtil`, `FeatureUtil`, `NamespaceUtil` | 2,973 |
| Implied specialization table | `ImplicitGeneralizationMap`, whose entries are commented with the constraint each implements | 599 |
| All metaclass adapters, including the three above | `adapter/`, 124 files | 9,222 |
| Model-level expression evaluation | `expressions/`, 47 files | 2,534 |
| Derived properties and operations | `delegate/`, 409 files | 17,773 |
| Validation | `KerMLValidator` (42 checks), `SysMLValidator` (74 checks) | 3,032 |
| Metamodel | `org.omg.sysml.model`, EMF, mostly generated | 289,878 |

The first three rows, about 4,400 lines, hold the core of name resolution, but they depend on more:

- **derived properties:** effective names come from `Feature_namingFeature_InvocationDelegate`;
- **steps that run after parsing:** `KerMLLinker` runs a post-processor on every element, and some of
  them add elements, such as result parameters (`postprocessing/`, 40 files);
- **transformations:** looking a name up in the result of an expression first transforms the
  expression (`NamespaceUtil.getResultNamespaceFor`);
- **the evaluator:** package filters and semantic metadata are evaluated during resolution
  (`Package_includeAsMember`, `TypeAdapter.getBaseTypes`).

**How much has to be ported.** The phase 0 inventory (2026-12-16) lists it method by method. It combines
what can be reached in the pilot's code with what ran on the standard library, the pilot's examples and
tests, and the HAMR models. Counting only code, without comments and imports:

| To port | Methods | Lines of code |
|---|---|---|
| Phase 1: elements added after parsing, and what loading runs | 107 | 894 |
| Phase 2: resolution, with the evaluation it needs | 752 | 5,802 |
| Phase 4: validation checks and what only they use | 214 | 1,934 |
| **Total** | **1,073** | **8,630** |

Class headers and fields are another 1,356 lines. Evaluator operators that nothing ran (457 lines) are
ported only if a filter or property value needs them. The files in scope have 16,507 lines in all; the
rest is unused, or is plumbing that Slang does not need. The code to port is all under EPL-2.0.

Some work has no line count, because the pilot gets it from Xtext and EMF:

- **building the model from parse trees,** which the three Xtext grammars describe (4,138 lines), for 175
  metamodel classes. This is probably the largest item;
- **lazy linking:** 34 stored references are what resolution fills in, each when it is first read, with
  Xtext detecting cycles in addition to rule 5 below;
- **what EMF provides:** ownership kept consistent in both directions, ordered lists without duplicates,
  about 85 properties that return another property, and properties computed on demand.

The list is not fully closed: a filter can read any metamodel property by name, so a user's model can need
a derived property that is not on it. Reading one that is not ported must be an error.

Name lookup, from `KerMLScope.resolve` and `KerMLScopeProvider.scopeFor`:

1. In the current namespace: owned memberships (by name and short name), then inherited ones
   (through conjugation, owned specializations, implied specializations and feature chaining), then
   imports.
2. If nothing matched, the same in the enclosing namespace, and so on out to the root namespace,
   then the global scope. If the first segment of a qualified name matched but the rest did not, the
   search stops: the name is shadowed.
3. From outside a namespace only public members are visible; protected ones are also visible through
   inheritance. `import all` ignores visibility.
4. For the target of a redefinition, the search starts with the inherited members.
5. An import, specialization or membership that is being resolved is skipped during its own lookup,
   which is what stops circular lookups.

These rules are an overview, not a specification. The port follows the code, which also has these
cases:

- **Where a search starts** depends on the kind of reference. A connector end's reference can start
  outside the connector; a later segment of a feature chain is looked up only in the feature before it;
  a feature's type skips enclosing expressions; and some expressions are searched through their
  result (`KerMLScopeProvider.getScope`, `NamespaceUtil`).
- **What counts as a match** depends on the kind of element expected, and on whether the reference wants
  a membership or the element itself.
- **All generalizations are searched,** even after a match, to prefer a feature that redefines another.
- **The search is shadowed** once it has entered a namespace whose name matched a segment, not whenever a
  first segment matches.
- **Recursive imports** still see only public nested namespaces, even with `all`.
- **Package filters** decide which members an import brings in.

### F5. The pilot accepts HAMR's library, but not all HAMR models

The pilot ran headless over each of the 51 directories of HAMR's SysML test models, together with
`sysml-aadl-libraries`. It reports no errors for the AADL/HAMR library itself or for the isolette.
To the pilot, GUMBO is only the text of a `language "GUMBO"` block, so it is not checked.

| Result | Directories |
|---|---|
| No errors | 27 |
| Errors, and a usage has the same name as its type | 15 |
| Other errors | 6 |
| AGREE models (not HAMR input) | 3 |

**Same name as its type.** `part producer_p_p1: producer_p_p1;` is common in HAMR models. The type
name is looked up from inside the owner, where the nearest `producer_p_p1` is the part itself. So
the part is not typed by a definition, and references to its ports then fail too. HAMR accepts this
only because it keeps types and usages in separate maps.

**The other six:**

- a part typed by an enumeration, `part mode: Mode;` (`GumboC`, `SystemTesting/injection`);
- a `constraint def` nested in a part definition that refers to the part's ports (`GumboLibrary`,
  `gumbo-verus/structs_arrays`). A definition is not part of its owner's instances, so the ports are
  not accessible from it;
- a port redefinition, `port :>> speed`, that leaves out the port's direction
  (`Ros2/turtle-control-naming`, `Ros2/turtle-control-logging`).

**Each cause has a fix that both the pilot and today's HAMR accept.** Each was tried on one model, and
the AIR was compared before and after, ignoring source positions:

| Cause | Fix | Tried on | AIR |
|---|---|---|---|
| Usage named like its type | qualify the type: `part producer_p_p1: Pkg::producer_p_p1;` | `aadl_port_types/event` | identical |
| Part typed by an enumeration | `attribute mode: Mode;`, as the isolette already does | `GumboC` | **field order changes** |
| `constraint def` using the part's ports | `constraint` instead of `constraint def` | `gumbo-verus/structs_arrays` | identical |
| Port redefinition without a direction | `out port :>> speed` | `Ros2/turtle-control-logging` | identical |

The field order changes because `Instantiate` collects a data type's `part` members first and its
`attribute` members second, rather than in the order they are declared. In `GumboC::Rec_i`, `mode` moves
from between `vals` and `t` to the end.

### F6. Performance is not a concern in the pilot

On the development Mac the pilot takes 1.5-1.8 s to load the whole standard library and 1.5 s to
link and fully validate the isolette with the AADL library (29 files), in about 150 MB of heap. For
comparison, `sireum hamr sysml tipe` takes 7.7 s of wall time on the isolette, but that also
includes JVM startup, instantiation and resolving the AIR.

### F7. Licensing

- The pilot changed license between tags 2026-03 (LGPL-3.0) and 2026-04 (**EPL-2.0**).
- `hamr/sysml` is under Sireum's BSD-2 license.
- EPL-2.0 covers "Modified Works". A Slang translation of the pilot's Java and Xtend is probably
  one, so the ported files stay under EPL-2.0 (D9). Nothing here is legal advice.
- `hamr-sysml-parser`'s README and published license said LGPL-3.0 until its 2026-10 release; they now
  say EPL-2.0.
- Sireum already ships code derived from the pilot: the generated SysML and KerML parsers. Bundling
  the standard library (D4) would add more of the pilot's files, whichever option is chosen.

How the two licenses differ for code that we distribute:

| | BSD-2 | EPL-2.0 |
|---|---|---|
| Source of the code and of changes to it | need not be provided | must be available under EPL-2.0 (section 3) |
| Other code in the same program | unaffected | unaffected if it is not a modified work of the EPL code |
| Binary distribution | keep the copyright notice and disclaimer | allowed under another license, if that license carries EPL's disclaimers and leaves the source rights intact, and recipients are told where the source is |
| Patents | not mentioned | contributors grant a license; it ends for anyone who sues claiming the program infringes their patent |
| Commercial distributors | nothing extra | must defend and indemnify other contributors against claims caused by their own product (section 4) |
| Combining with GPL code | allowed | not allowed, unless the authors add the optional "secondary license" notice |

## Options

| | A. Use the pilot as a library | B. Port its resolution core to Slang | C. Rewrite from the spec, pilot as test oracle | D. Keep improving the current resolver |
|---|---|---|---|---|
| Matches the pilot | exactly | closely, checked by tests | as well as the tests show | case by case |
| KerML | yes | yes | yes | needs a new model anyway |
| Written in Slang | no (Java, Xtext, EMF, Guice) | yes | yes | yes |
| Native image | uncertain: EMF and Guice rely on reflection | as today | as today | as today |
| Size shipped | the headless kernel jar is 133 MB, though it includes unneeded parts | small | small | small |
| GUMBO | a second parser and tree, with GUMBO and positions matched up afterwards | one tree | one tree | one tree |
| License | EPL-2.0 dependency | probably EPL-2.0 files | BSD-2, if written without copying | BSD-2 |
| Following new releases | bump the version | re-port changes in the files on the phase 0 list | re-read the spec | none |

**Decided: B**, with the pilot itself as the test oracle. It gives the behavior we want in the language
the rest of the front end uses. Phase 0 put it at about 8,600 lines of code (F4).

A is still useful as a development tool: it is how F2 and F5 were measured.

A was considered again on 2026-12-17, after the inventory (F4), and B was kept. A possible later
experiment: run the pilot in a native image, and compare its speed with the port's.

## Design (proposed)

### D0. A new front end, with AIR as the boundary

The new front end goes from source files to AIR and shares no data structures with the current one.
What stays fixed is what the rest of HAMR sees:

| Kept | Why |
|---|---|
| The ANTLR parsers (`hamr-sysml-parser`) | already generated from the pilot's grammars, for both languages (F3) |
| AIR (`ir.Aadl`), including the GUMBO AST inside it | the input to `ModelUtil.resolve`, codegen and Logika |
| `FrontEnd`'s role for its callers (CLI, language server): files in, resolved models and messages out | they need the models and messages, not how they were computed |

Everything between is new: the element model (D1), the resolver (D2, D3) and the translation to AIR
(D5). `SysmlAst`, `SysMLAstBuilder`, `stipe` and `Instantiate` are not used by it, and are deleted at the
end (phase 5), along with `SysmlAst`'s generated JSON, MsgPack and transformer code in `hamr/air`.

The new front end gets its own module, `hamr/sysml/kerml` (`hamr-sysml-kerml`). That keeps the two from
getting mixed together, and keeps the EPL-2.0 files separate from BSD-2 ones (D9).

### D1. One element model for KerML and SysML

Add a model of KerML's abstract syntax, built directly from the parse trees of both file types. SysML
is defined on top of KerML, so a SysML `part def` is an element whose kind specializes a KerML kind.

- **Compact, not generated.** One `Element` type with a kind, declared name and short name, owner,
  owned relationships and position. A table says which kinds specialize which, for the checks the
  pilot does with `isInstance`. The EMF classes are not ported.
- **Relationships are explicit:** membership (with visibility), import, specialization, subsetting,
  redefinition, feature typing, conjugation, feature chaining.
- **Positions as the pilot counts them.** Offsets and lengths that are compared with the pilot's count
  UTF-16 code units, as Java strings do; Slang's `C` is a whole code point, so a character outside the
  Basic Multilingual Plane counts once in Slang and twice in the pilot.
- **Ids instead of object references.** The model is a cyclic graph, and Slang's immutable types
  cannot be cyclic. Elements refer to each other by id: a file index plus an index within the file.
- **The per-file model is immutable,** so parsing and building it stay parallel and cacheable per
  file, as today. A file index is only meaningful within one set of loaded files, so a cached file is
  renumbered when it is used in another.

### D2. Resolution results and implied elements live beside the model

The source models are never changed. Two things are kept next to them, in a mutable `@record` that is
the resolver:

- **Resolution results:** a table from reference to element. A reference is identified by the place
  it occurs and its role, and records what kind of element it expects.
- **Implied elements:** elements and relationships that no source file contains, which the pilot adds
  after parsing or while resolving: result parameters, implied specializations, binding connectors.
  Each has a stable id of its own, an owner, the rule that created it, and the source element it
  comes from, which is used when an error has to point somewhere.

As in the pilot, resolution is on demand, because finding a name can require resolving an import or a
specialization first. The "being resolved" set (F4, rule 5) is ported exactly.

**When a result is final: as in the pilot** (decided 2026-12-19, after a Codex review found that the
earlier rule here, recomputing any result found while something was skipped, is not what the pilot does).
While some reference is being resolved, part of the model is skipped, so a result found then can differ from
one found later. The pilot does not correct this in general, and neither does the port:

- a resolved link stays resolved; a failed one is recorded as failed until the validator clears the
  failures after transforming a resource (`KerMLResourceValidator`), or until the resource's contents change:
  Xtext keeps a resource's unresolvable proxies in its cache (`OnChangeEvictingCache`), which any change to an
  element in the resource evicts (a child added, a value or reference set to something else; not a proxy
  resolving). Adapter caches are cleared by their own rules. The port keeps the same link states and the same
  invalidations (`Model.changes` counts each file's changes; `Resolver.link` tries a failed link again once its
  file has changed since it failed);
- the order of work follows the pilot: transform a resource, clear the failed links, then resolve every
  reference;
- tests resolve the same files in different orders and compare each with the pilot run in the same order;
  where the pilot's results depend on the order, that is recorded (phase 2 plan, step 7).

**Cost.** Assigning or returning a stored `@record` copies it, so the resolver is passed as a
parameter and never returned or stored a second time. Its tables hold immutable values, which are
shared, not copied. The pilot's speed (F6) says nothing about a Slang version, so phase 2 measures it.
Speed matters more than memory (D11).

### D3. Port in the pilot's structure

Keep the pilot's method names and structure where Slang allows, and note the pilot file, method and
tag each piece came from. Review and later updates then amount to comparing two files. The table covers
the core; the phase 0 list completes it.

| New part | Ported from |
|---|---|
| Lookup | `KerMLScope`, `KerMLScopeProvider`, `KerMLGlobalScope` |
| Inherited members, redefinition | `TypeAdapter`, `NamespaceAdapter`, `TypeUtil`, `NamespaceUtil` |
| Effective names, feature chains | `FeatureUtil`, `FeatureAdapter` |
| Implied specializations | `ImplicitGeneralizationMap`, and the metaclass adapters |
| Elements added after parsing | `postprocessing/` |
| Derived properties | `delegate/`, those that resolution and validation use |
| Evaluation | `expressions/` (D8) |
| Diagnostics | the checks of the two validators |

### D4. The real standard library

Bundle the published library files and drop the mock. The library is resolved once, before the
user's files, and its resolved form is built into Sireum, as Slang's runtime library is: the native
image is built with it already checked, and on the JVM it is resolved once per process (D11).

`sysml-aadl-libraries` stays a source path supplied with the model, as now.

### D5. Translate to AIR from the element model

Write a new translation from resolved elements to AIR. Port the *rules* in `Instantiate` and
`InstantiateUtil` (about 1,450 lines), not their structure: which definitions are AADL component
categories, how ports, connections, bindings, properties and data types are mapped, and which models
are rejected with which message. The existing front-end tests and expected AIR pin these rules down.

`ConnectionInstantiator` and `ModelUtil.resolve` still run after the translation. Other things that
have to stay as they are: source positions (the CLI uses them to select a system by line), the
default queue size of 1, and the qualified names of types used only in GUMBO, which cause those types
to be instantiated.

Two things the current code does by accident of its structure need a decision when they come up:

- a data type's `part` fields are listed before its `attribute` fields (F5). Keep this at first, so
  that AIR stays identical;
- some errors are `halt`s (D7).

Until phase 5 both front ends exist, and an option selects the new one, so that their AIR can be
compared on every model.

### D6. Models that the pilot rejects are fixed (decided)

HAMR resolves and validates as the pilot does, with no HAMR-specific exceptions. The 21 HAMR model
directories of F5 that the pilot rejects are fixed, using the forms in F5.

- **Fix them now, before the resolver changes.** Today's HAMR accepts the fixed forms, so this does not
  have to wait, and phase 3 can then require identical AIR.
- **Where they are:** 15 directories are in `loonwerks/INSPECTA-models`; 6 are in `hamr-codegen-test`
  (`GumboC`, `GumboLibrary`, `SharedMemorySafety`, `SystemTesting/injection` and the two `Ros2` ones).
  HAMR models in other repositories have not been checked.
- **Expected results:** the enumeration fix changes field order, and with it the generated code for
  those types, so those expected results need approval before they are updated.
- **Keep them valid:** `hamr-codegen`'s CI runs the pilot on every SysML model directory of its tests
  and of INSPECTA-models (`bin/scripts/pilot-check.sh`; the AGREE models and, until it is fixed,
  `GumboC/sysml` are skipped).
- **Users' models** can have the same problems. For the causes in F5, the error says how to fix the
  model, not only that a name was not resolved.

**Port directions (decided).** A data or event-data port gives its direction only on its payload, inside
the port: `port cmdVel : DataPort { in :>> type : Twist; }`, not `in port cmdVel …`. This is the form of
the AADL working group's SysML examples and of the pilot's own examples, where no port has a direction
of its own. It matters for redefinitions: the pilot rejects `port :>> cmdVel { … }`, as HAMR's
platform-provided remaps write, when the redefined port has a direction and the redefinition does not
restate it (`KerMLValidator.checkRedefinitionDirection`). The HAMR test models were changed to this form
(258 ports; their AIR changes only in positions). Event ports still put the direction on the port,
because `EventPort` has nothing inside to carry it (Q9).

Two of today's mistakes also change what is accepted or what a name means. Compare the old and new
resolvers on all models to find any that depend on them:

- references to private members become errors;
- a name binds to the nearest declaration, where today it can bind to an outer one.

### D7. Error handling

No `halt` on user input. Every unsupported construct is an error with a position, and resolution
continues after an error. The position problems listed in `hamr/codegen/doc/TODO.md` ("hamr/sysml:
lost lexer errors...") should be fixed first or at the same time, since the new model takes its
positions from the same code.

### D8. Expressions and GUMBO

KerML expressions are elements of the model like everything else, with names to resolve (`size(x)`,
`x#(i)`, `->exists {...}`, units). They do not use Slang's `AST.Exp`. This replaces the earlier
`SysmlAst.Exp` design, which was never implemented.

GUMBO is different: its clauses go into AIR as the GUMBO AST, which uses Slang expressions, and
`GclResolver` resolves them there. So the new builder still translates the contents of
`language "GUMBO"` blocks to that AST. The names in it that refer to the SysML model, such as the
types of state variables and method parameters, are resolved with the new resolver. One goal from the
earlier design still applies: users should not have to write `GUMBO__Library::` by hand.

**GUMBO in SysML, later (decided).** This port keeps GUMBO embedded in `language "GUMBO"` blocks, through
HAMR's changes to the SysML grammar. Later, GUMBO will be written natively in SysML, as SysML elements
(requirements, constraints, calculations, attributes, marked with metadata), and the embedded form will
remain supported as a deprecated feature. Native GUMBO lets the pilot's rules resolve and validate
contracts like any other element; today the pilot sees a GUMBO block only as text. So that it can be
added without reworking phase 3:

- the translation to AIR's GUMBO AST works from one internal form of a contract, which the embedded
  form's builder produces now and a native form's builder can produce later;
- HAMR's own grammar changes (`TextualRepresentation` for GUMBO blocks, `AndExpression` for temporal
  operators, `Name` for GUMBO keywords used as names) stay separate from the generated builder, so they
  can be kept for the deprecated form.

The most developed prior art is loonwerks' `SysML-CASE` (`GUMBOLib.sysml`, `GUMBO_Definitions.sysml`,
`SW.sysml`), which the pilot accepts without errors together with the AADL working group's library. It
marks GUMBO elements with semantic metadata: `#statevar` on a usage, `#gumbofunction` on a `calc def`,
and `#initialize`, `#compute`, `#guarantee`, `#assumption`, `#cases`, `#invariant`, `#integration` on
constraints (combined, as in `#initialize #guarantee constraint …`). GUMBO's built-ins are library
calculations (`HasEvent`, `NoSend`, `In`) and constraint definitions (`All`, `Exists`, `ExistsIn`, taking
an expression as predicate). Its comments note what is still open: AGREE's `->` and `pre`, and typed
literals (`u8`, `u16`, `s32` declared as units as a stopgap). Earlier prior art is in INSPECTA-models'
`AGREE-SysMLv2`: Collins' GUMBO-to-SysML
transformation (`GUMBO_SysMLv2/`, with a document and tools both ways: a `<Part>_GumboContract` package
per part, `attribute` for state, `calc def` for functions, `requirement def` with `require constraint`
for contracts) and AGREE contracts marked with semantic metadata (`agree-in-constraint-language/`). It
leaves open, among others: marking contract kinds by metadata rather than by name, typed literals
(`96 [s32]`), pre-state values, event tests, compute cases and handlers, information flow, and R2U2's
temporal operators. The form is worth agreeing with the AADL working group.

**Operators are library functions.** The standard library's Kernel Function Library (17 files, 1,217
lines) declares every KerML operator as a function, and the pilot resolves `a + b` to
`DataFunctions::'+'`, `p implies q` to `ControlFunctions::'implies'`, and so on
(`ExpressionUtil.getOperatorQualifiedNames`). The current HAMR front end ignores these declarations and
maps operators straight to Slang's. The new resolver follows the pilot, which has these consequences:

- **The declarations say which operands are evaluated only when needed.** The second operand of `and`,
  `or` and `implies` is declared as an expression (`in expr secondValue`), so these short-circuit. `&`
  and `|` take plain values, so they do not. KerML has no implication that always evaluates both
  sides. The translation to GUMBO's AST must keep this distinction.
- **They are mostly signatures, not definitions.** A few functions have a body, such as `!=` as
  `not (x == y)`. `+`, `implies` and `forAll` do not: their meaning is given by the specification and by
  the pilot's evaluator (`expressions/`, 2,534 lines), where it implements them. It does not implement
  all: `forAll` and `exists` are not in it. Two uses are separate: resolution itself needs evaluation
  for package filters and semantic metadata (phase 2), and the translation to AIR needs it for property
  values (phase 3). Contracts are not evaluated; they are translated.
- **They do not give us type checking.** The pilot reports nothing for `p implies a` or `p + a`, with
  `p` a Boolean and `a` an Integer. HAMR keeps checking GUMBO expressions with Slang's type checker.
- **HAMR's base types do not match their parameter types.** `Base_Types::Integer_32` is a `part def`,
  not a `DataValue`, so operators on it get the pilot's warning "Bound features should have conforming
  types". HAMR has to accept them without that warning.
- **HAMR's extra operators need a declaration and a meaning.** Names like `'->:'` (implication that
  evaluates both sides) are built into `SysMLAstBuilder` today, and the pilot cannot resolve them. With a
  KerML library that declares `function '->:'`, it resolves `'->:'(p, q)` without errors. That covers
  only the name: `GclResolver` does not take functions from KerML. So the translation of GUMBO has an
  explicit table from a resolved library function, standard or HAMR's, to the Slang operator it
  becomes, including whether it short-circuits.

### D9. Licensing of the ported files

The ported files are published under EPL-2.0. Being public is not enough by itself: they cannot be
relabeled as BSD-2.

- **In the repository:** the ported files are in their own module, with a copy of the EPL-2.0 text. Each
  file keeps the copyright and contributor notices of the pilot files it came from, and says that it
  was translated to Slang and changed, and from which release.
- **In releases:** `sireum.jar` contains the compiled code, so releases need a notice that says which
  part is under EPL-2.0 and where its source is.
- **Everything else** stays under BSD-2, including new code that contains nothing from the pilot. A
  ported file is EPL-2.0 as a whole, so keep original HAMR code (such as the translation to AIR) in
  files of its own.
- **The pilot's library and test files** that we bundle (D4 and Testing, 1) come from the same
  repository, so they keep its notices too.
- **Old headers:** 11 source files in the 2026-10 release, 10 post-processors and a test, still carry an
  LGPL-3.0 notice, although the repository's license is EPL-2.0. This does not affect the port: the
  inventory (F4) found nothing in them to port. The post-processors contain only a constructor and a
  typed accessor.
- **`hamr-sysml-parser`:** done; its README and published license now say EPL-2.0.

### D10. KerML files written by users

Components, ports, connections and bindings are modeled in SysML v2 with the AADL libraries. A KerML
file can declare things such a model refers to. HAMR resolves every KerML declaration, but translates
to AIR only those that the AADL model uses.

The main case is data types. Today a HAMR data type is an enumeration or a `part def` that
specializes `AADL::Data` (`Instantiate.isDatatypeH`), and a port's payload is declared as
`inout part type : Data`. These KerML forms were tried on the pilot, as the payload of a `DataPort` and
as a field of a SysML data type:

| KerML declaration | Pilot |
|---|---|
| `datatype Reading { feature raw : Base_Types::Integer_32; }` | accepts, as a payload and as an `attribute` field |
| the same with `ScalarValues::Integer` | accepts |
| `struct Reading specializes AADL::Data { composite feature raw : Base_Types::Integer_32[1]; }` | accepts, as a payload and as a `part` field, but not as an `attribute` field |
| `datatype Reading specializes AADL::Data` | error: a data type cannot specialize a class |

So a KerML `datatype` can never be an `AADL::Data`, and HAMR needs a rule for it (Q8). Proposed:

- A `struct` that specializes `AADL::Data` is treated like the equivalent `part def`.
- A `datatype` used as a payload or field becomes a struct data component. This is HAMR's own rule; the
  data type does not become an `AADL::Data`.
- Its fields are the features that the user's data types declare: inherited ones first, then its own,
  in declaration order, with a redefined feature replaced in place. Features that come from the
  standard library, such as `self`, are not fields.
- A field must have exactly one value and exactly one type. Arrays, optional values, derived features,
  several types on one feature, and recursive data types are errors at first.
- Each field must have a type HAMR can generate code for: a `Base_Types` type, an enumeration, or
  another data type that follows these rules.
- `ScalarValues` types such as `Integer` and `Real`, and data types that specialize them, have no size,
  so they are errors that suggest the `Base_Types` alternatives.

### D11. Speed comes first, memory second

The front end must be fast, more than it must be small. Every design choice is judged by its speed, and
memory is spent where it buys speed:

- **Parallel work** wherever files or elements are independent: parsing and building per file (D1),
  resolving and validating independent parts of the model, with `@par` and fork-join blocks.
- **Incremental work:** cache per-file results and resolution results, and after a change redo only
  the files that changed and what depends on them. This needs the dependencies between files and
  between resolution results to be recorded as they are computed.
- **A prebuilt standard library** (D4), so that no run resolves or validates it again.
- **Measure:** phase 2 and later phases record time and memory for the standard library, the pilot's
  examples and the HAMR models, and compare them with the pilot (F6).

## Testing

1. **The pilot's own tests, ported.** 432 Xpect files (304 KerML, 128 SysML) with expectations written in
   comments: 492 `errors`, 279 `noErrors`, 236 `scope`, 194 `linkedName` and 75 `warnings`. None of them
   are AADL models. This needs a reader for the format that also sets up what each test asks for: the
   other files it loads and its restricted global scope. `linkedName` says what a reference resolves
   to. `scope` lists the names visible at a point: without `...` it compares the whole listing of the
   scope; with `...` it only checks that each listed name resolves in the scope (and that names marked
   `!` do not), so it tests lookup, not listing.
   The error tests check messages, so the port keeps the pilot's wording. Every file also checks that
   no issue is reported outside the lines its `errors`, `warnings` and `noErrors` statements cover.

   The reader is `Xpect` in the new module, `hamr/sysml/kerml` (phase 0). It follows Xpect 0.3: how a
   statement's target and next line are found, how expectations are split and compared. It was checked
   against the pilot: run on its own tests as Xpect sets them up, the pilot's results match every
   expectation the reader found, in all files the pilot runs (`queryx/failing` is not run by the pilot,
   and fails). It reports what it does not support, such as comments inside an `XPECT` statement,
   rather than reading it differently.
2. **Comparison with the pilot.** Run both over the standard library, the pilot's 313 example files and
   every HAMR model, and compare what each reference resolves to. The pilot runner lists every reference
   with its target. References are matched by file, position and role, and targets by file and position.
   The pilot's own ids are random and cannot be used. In the 34,266 references listed so far, none has
   an implied element as its target. The runner does not list the specializations that the pilot adds,
   so a wrong one shows up only if it changes what a name resolves to; phase 2 may need a second
   listing for them. Run this on demand, not as part of the build. Besides these sets,
   `ResolveCompareTest` and `ResolveOrderTest` compare the hand-written and evaluation models (constructs
   the other sets lack) and loonwerks' `SysML-CASE` (native GUMBO, D8; 2,854 references, all matching).
   `SysML-CASE` has no license file, so the tests download it at a fixed commit (`ExternalModels`),
   together with the AADL working group's library that it needs (CC BY-ND 4.0). HAMR's AADL library
   lacks `Base_Types::Data_Boolean`.
3. **Unchanged AIR.** For every model with expected AIR, the new front end must produce identical
   AIR, including positions and order, as the existing tests already check. A second comparison without
   positions helps find the cause of a difference. Differences are reviewed one at a time; expected
   results are not regenerated.
4. **The F2 probes** as unit tests.

## Phases

| Phase | Content | Done when |
|---|---|---|
| 0 | *Done:* list the pilot code the port needs (F4), with its license headers; extend the pilot runner to list references and targets; regenerate `hamr-sysml-parser` from pilot 2026-10 (released as `4.20261216.d903d4d`); write the Xpect reader; fix the models (D6), except `GumboC`; run the pilot on the HAMR models in CI | the size of the port is known and accepted; the current front end passes its tests on the new parser; all the pilot's test and example files parse as they should; the pilot reports no errors on any HAMR model, and CI checks it |
| 1 | Element model; builders for KerML and SysML, including the elements added after parsing | the standard library, the pilot's examples and all HAMR models build; their owners, memberships and flags match the pilot's |
| 2 | Lookup, inheritance, effective names, implied elements, and the evaluation that resolution needs | every reference in the standard library, the examples and the HAMR models resolves to the same element as in the pilot, for each order of the files the same as the pilot in that order; `scope` and `linkedName` tests pass; speed and memory are measured and acceptable |
| 3 | GUMBO blocks; property values; translation to AIR, except KerML data types; the new front end behind an option | identical AIR for all HAMR models, and the existing front-end tests pass with it |
| 4 | Validation checks; `.kerml` in the CLI and language server; KerML data types (D10) | `errors`, `noErrors` and `warnings` tests pass, with any exceptions listed here; the pilot and HAMR agree on which examples and models are valid; a SysML model that uses a KerML data type goes through codegen |
| 5 | Make it the default; delete the old front end, `SysmlAst` and the mock library | CI passes on all platforms |

Tests written against the old AST are replaced as it is deleted.

Phase 2 carries most of the risk, and it can be judged by itself before anything else in HAMR
changes.

### Phase 1 plan (proposed)

Phase 1 builds the element model (D1) from parse trees, for both languages, with the elements the pilot
adds after parsing. It is done when the standard library, the pilot's examples and all HAMR models build,
and their elements match the pilot's at the two points described under "Checking against the pilot".
Revised after a Codex review (round 3).

**The builder is generated from the pilot's grammars.** The three Xtext grammars (`KerMLExpressions`,
`KerML`, `SysML`, 4,138 lines) say how each rule builds the model: `ownedRelationship += X`,
`isAbstract ?= 'abstract'`, `typedFeature = [SysML::Feature | QualifiedName]`, `{SysML::Namespace}`.
`hamr-sysml-parser` turns the same grammars into the ANTLR 4 grammars HAMR parses with. An analysis of
the grammars (`grammar/xtext_analyze.py` in the archive folder, with self-tests) found:

- **A small part of Xtext is used:** assignments (`=`, `+=`, `?=`), cross-references, actions `{T}` and
  `{T.f += current}`, fragment, enum and data type rules, and a few syntactic predicates, which only
  affect parsing. No unordered groups and no rule parameters.
- **The two grammars match rule by rule.** Every Xtext rule that is used has its ANTLR 4 rule `ruleX`, and
  for each of the 269 KerML and 528 SysML rules, both produce exactly the same sequences of children.
  HAMR's grammar with GUMBO differs in three rules, all HAMR's own changes: `Name` (GUMBO keywords used as
  names), `AndExpression` (temporal operators) and `TextualRepresentation` (GUMBO blocks); and it has 64
  rules of GUMBO itself.
- **The children determine the reading.** An ANTLR 4 parse tree gives a rule's children as a flat
  sequence of tokens and sub-rules. In both languages, no rule can produce the same sequence of children
  through two different assignments, calls or actions, so a generated builder never has to guess.
- **What the grammars write is small:** 172 element classes (and 2 enumerations, 2 data types); 31
  reference features (such as `typedFeature`, `general`, `importedMembership`); 33 value features (names,
  flags, `direction`, `operator`, literal values); and the ownership features `ownedRelationship`,
  `ownedRelatedElement` and `operand`. This is what the syntax writes, not all the state the model
  needs: see the write hooks and initialization below.

**What the generated builder does, beyond assignments.** Following the parser that Xtext generates
(`Internal*.g`), it implements:

- **when an element is created, and of which class:** an element is created on the first assignment of
  its rule, or before a fragment call or an action that needs it, as the rule's return class (for
  example, the `Feature` of a constructor's result exists even if its argument list is empty);
- **the current element:** an unassigned call of an ordinary rule replaces the current element (`1`
  parsed through the whole expression hierarchy is a `LiteralInteger`, with no wrappers); a fragment call
  fills the current element; `{T}` creates a new element; `{T.f += current}` wraps the current element,
  repeatedly in `1 + 2 + 3`;
- **`?=`** sets its flag only when its syntax is present; an absent optional fragment changes nothing.

**Write hooks, written by hand.** Some assignments do more than store a value in the pilot, and the
builder calls hand-written hooks for them, from assignments and from actions alike. `operand += x`
creates a parameter membership, a feature and a feature value (`OperandEList`); setting `isReference`
also sets `isComposite` (`Usage_isReference_SettingDelegate`). The hooks are found by reading the
metamodel's implementation classes and setting delegates for every feature the grammars write.

**Initialization, from the implementation, not only the metamodel.** A table gives each element class's
initial values, checked against the pilot's implementation classes: the metamodel's defaults (such as
`isUnique = true`), and what the code changes (a `FeatureChainExpression`'s operator is `"."` from its
constructor, as for index, collect and select expressions; `Feature.direction` defaults to null, not
to the enumeration's first literal).

**Values are decoded in one place.** The value converters (67 lines in the pilot, plus Xtext's defaults
for terminals) and the post-processors that unescape strings and names (such as
`LiteralStringParserPostProcessor`) are ported as the pilot divides them, so that nothing is decoded
twice. Numbers keep the pilot's ranges: `DECIMAL_VALUE` is a Java `int`. Enumeration values from data type
rules (such as `EntryActionKind`) are converted as the pilot converts them.

**HAMR's grammar changes and GUMBO** are written by hand around the generated code: the three rules
above, and GUMBO blocks, whose contents are still translated to AIR's GUMBO AST by the existing code.

**Parse trees.** Keep `hamr-sysml-parser`'s ANTLR 4 parsers. One pass converts ANTLR's parse tree to
Slang's `ParseTree`, keeping every token's position (a node with no children has none of its own, so
positions come from tokens). Measure parsing, conversion and building together on the standard library,
against the pilot (F6). If ANTLR is too slow, Sireum's LL(k) parser generator is not a drop-in
replacement: some rules need unbounded lookahead (an `InstantiatedTypeMember` is a qualified name or a
feature chain that starts with one), so the grammar would have to be reworked first (D11).

*Measured (step 1, 2026-12-17)*, on the standard library (94 files), single-threaded after warm-up:
ANTLR with LL prediction, as HAMR parses today, about 340 ms; with SLL prediction first and LL only after
a syntax error, 25–40 ms, giving identical trees on the library and the pilot's examples; with the
conversion to `ParseTree`, about 50 ms; with the files in parallel, about 10 ms. The pilot's own parser,
which also builds its elements, takes about 74 ms, and loading with post-processing about 266 ms.
Building is not measured yet; it has the difference to the pilot's 74 ms to fit in.

**The element model** (D1), per file and immutable:

- an element has an id (file index, element index), a class, and its **container**: the element that
  owns it, the containing feature (`ownedRelationship`, `ownedRelatedElement` or `operand`) and its index
  there. KerML's `owner` is different and derived: a part's container is its feature membership, but its
  owner is the definition;
- its values, and for each feature **whether it was written in the source** and where: a post-processor
  needs to know whether `isComposite` was written, and validation reports a duplicate name at the name;
- references, each identified by element, feature and index, in one of three states: **absent**; a
  **name to resolve**, with its spelling, qualified name segments and position, resolved in phase 2 into
  the resolver's table (D2); or a **known target**, set in phase 1 (a post-processor sets a feature
  typing's `typedFeature` to the feature that owns it). Phase 2 keeps known targets;
- files are built in parallel and cached by content (D11);
- **a file's elements are stored as arrays per field (decided, by measurement):** the class, container,
  containing feature and index, and position of element *i* are entry *i* of one array each; its
  children and its values and references are ranges of shared arrays, given by start indices. Typed
  accessor functions generated from the class table (such as `FeatureTyping.typ(file, e)` for the pilot's
  `getType()`) keep the ported code close to the pilot's.

*Measured (step 2, 2026-12-18)*, on the standard library as the pilot's parser makes it (94 files, 93,338
elements, 30,044 values, 18,949 references), single-threaded medians after warm-up, in milliseconds. Three
layouts were built from the same events and read by the same four workloads, which gave identical results.
"Owners" walks from each element up to its nearest namespace, "names" makes each namespace's table of
memberships by name, "references" reads what typings, redefinitions and subclassifications refer to, and
"flags" reads `direction`, `isComposite` and `isAbstract`:

| Layout | Build | Build, parallel | Owners | Names | References | Flags | Heap kept |
|---|---|---|---|---|---|---|---|
| A: a datatype per class (167, generated) | 51.5 | 7.4 | 9.3 | 18.4 | 5.3 | 4.3 | 17.9 MB |
| B: one datatype, values in slots | 41.4 | 5.9 | 8.8 | 17.9 | 8.1 | 8.8 | 25.2 MB |
| C: arrays per field | 31.4 | 4.4 | 4.3 | 14.4 | 5.8 | 7.2 | 8.0 MB |

C builds about 40% faster than A, walks containers twice as fast and keeps less than half the memory;
A is faster only at reading particular fields, by 1 to 3 ms over the whole library, since C scans an
element's few values (0.3 per element here). Arrays of integers also suit the rest of the design: element
ids are (file, index) (D2), results live beside the model, and files cached by content serialize
directly (D11). Not included: walking the parse tree, which costs the same in every layout, and value
positions. The measurement (the pilot dump, the generator and the Slang code) is in `layout/` in the
archive folder.

*Written (step 2, 2026-12-18):* the element model, with no metamodel knowledge, in `hamr-sysml-kerml`
(`model`: `ElementFile`, `ElementFileBuilder`, which numbers elements in containment pre-order as the
pilot's `eAllContents` does, and `ClassTable`); and what is generated from the pilot's `SysML.ecore` in a
new module, **`hamr-sysml-pilot`, under EPL-2.0** (D9; `pilot/license.md`): the class table (175 classes,
85 stored features, 7 enumerations), class and feature ids, enumeration literals, and typed accessors,
generated by `bin/regen-metamodel.cmd` at the release in `Pilot.scala`. The ported code of the later steps
goes in `hamr-sysml-pilot` too. `sireum.jar` then contains EPL-2.0 code, so releases need the notice D9
describes.

*The builder (step 2, 2026-12-18).* `hamr-sysml-kerml` reads Xtext grammars (`xtext`) and builds from them,
for each parser and fragment rule, an automaton over the rule's parse tree children (keywords, terminals,
rules), each transition carrying what the child means; actions sit on transitions that read nothing. A rule
node's children are read through its automaton, keeping each path, and the accepting path is carried out on
`ElementFileBuilder` with Xtext's creation protocol (`build.TreeBuilder`). It knows no metamodel: the class
table comes in, and features it does not store go to hooks. `hamr-sysml-pilot` holds the pilot's three
grammars, embedded as they are (`Grammars.scala`, generated by `bin/regen-pilot.cmd`), and the two hooks
ported from the pilot: `operand` (`OperandEList`: a `ParameterMembership` with a `Feature`, direction in,
bound to the operand by a `FeatureValue`) and `isReference` (it sets `isComposite` to its negation). These
are the only features the grammars write that the metamodel does not store.

- **Result:** the elements built from HAMR's parse trees match those the pilot's parser makes, in
  structure, values, references and positions (of elements and of references), for the standard library (94 files, 93,338 elements), the pilot's KerML
  and SysML examples (58 and 255 files, 8,306 and 54,266 elements) and HAMR's test models (the code
  generator's, with INSPECTA-models, and the front end's: 465 files, 105,834 elements); 261,744 in all
  (`PilotCompareTest`, against `PilotDump`'s listings; EMF does not list a value equal to its default, so
  neither does the comparison; a value of another kind than its feature's, such as text for an enumeration,
  does not match). Each dump has to cover its folder's files, but for the one the pilot rejects (AGREE's
  `Integer_Toy`). The only file left out is a front-end lint test that is meant not to parse.
- **Positions** are those of the elements' nodes in Xtext's node model. An element that a rule creates
  (lazily, or by an action) spans from the rule's first token to the last token read before the rule's
  next action, or its end: an action makes a new node the parent of the rule's node so far
  (`insertCompositeNode`), and the rule's later tokens go into the new node. An element with no tokens is
  placed, with length 0, where the last token read ends (the hidden tokens after it are not in the node
  model yet), but for the root of a file with no visible tokens, which spans the whole file (its node has
  the file's hidden tokens). Elements the hooks create have no position, as in the pilot. HAMR's offsets count code
  points and the pilot's UTF-16 units: they differ only after a character outside the Basic Multilingual
  Plane, which none of the compared files has.
- **Pilot behavior beyond the grammars,** found by the comparison: a requirement's short name is its `reqId`
  (`RequirementUsageImpl` and `RequirementDefinitionImpl` set it so; since step 4 the class table's
  redefinitions give this, see below); and the
  initialization table (`Initialization`): nine constructors in the pilot's model implementation set a value
  and make it the feature's default for the class, such as a `FeatureChainExpression`'s operator `"."` and a
  `FramedConcernMembership`'s kind `requirement`. They are defaults, not written values. A reference's
  spelling is Xtext's token text, with one space where hidden tokens separate two tokens (`~ FuelPort`).
- **GUMBO blocks** are built as the pilot builds them: `language "GUMBO" /*{ ... }*/` is a
  `TextualRepresentation` whose language is the string and whose body is the comment, as written. The GUMBO
  in it is translated to AIR in phase 3 (D8).
- **Right after parsing, names and strings are as written**, quotes, escapes and raw carriage returns
  included (token text is joined without `ST.render`, which drops carriage returns); the pilot decodes
  them in post-processors (step 4). Only numbers are converted while parsing. Enumeration values are
  matched to the metamodel's literals by name (the grammars list them in another order), including the
  five data type rules that return an enumeration (`EntryActionKind`, `DoActionKind`, `ExitActionKind`,
  `TimeTriggerKind`, `ChangeTriggerKind`), whose text is the literal.
- **HAMR's grammar:** its temporal expression levels pass their operand through, and its
  `BinaryTemporalExpressionReference` is read as the pilot's `EqualityExpressionReference`. Temporal
  operators belong to GUMBO, in phase 3.
- **One reading:** each DFA item keeps one path to it, whichever the construction reaches first, which is
  not always Xtext's first alternative. That is the grammar's reading only if every path that reads the same
  children carries out the same steps (actions, assignments, calls). `Dfa.ambiguities` checks this, and a
  test runs it on both languages: no rule of the pilot's grammars has two such paths. A grammar change that
  brings one in (HAMR's rules, native GUMBO, a new pilot release) fails the test, and has to say which
  reading it means.
- **Speed:** the automata are determinized when a language is created (subset construction), and child
  symbols and rules are looked up by ANTLR's numeric types. Spans are computed from leaves:
  `ParseTree.Node.posOpt` is memoized, which takes a lock, and cost a third of the time in parallel. On the library, after warm-up: building 400 ms
  single-threaded (3.5 s before), 65 ms with the files in parallel; parsing and building together in
  parallel, 75 ms (the pilot's parser alone, single-threaded: 74 ms). What remains is spread over Slang's
  general costs (`Z` arithmetic, boxing, sequence copies): reading children 31% (the path, extended for
  each child), `freeze` 18%.

**Elements added after parsing:** the inventory's phase 1, 107 methods (894 lines). This includes what
the post-processors call while files are loaded, such as `ElementUtil.unescapeString`, which the first
inventory placed in phase 2. They are ported by hand once the builder works.

*Done (step 4, 2026-12-18).* When the pilot loads a file, its linker installs proxies for the references
and then runs a post-processor on every element, in containment pre-order (`KerMLLinker.postProcessAll`).
None of them resolves a name: they read references only to see whether they are set (`eGet(ref, false)`).
`PostProcessors` (`hamr-sysml-pilot`) ports them; `Builder.load` is `build` followed by them.

- **What they do:** fill in the ends of relationships that the source leaves implicit (a feature typing's
  `typedFeature` is the feature that owns it, a subsetting's `subsettedFeature` is its last owned related
  element, as a known target); unescape names, strings and comment bodies; set flags (`isEnd` from an end
  feature membership, a parameter's direction from its membership, a usage's `isComposite` by its kind and
  place, `isVariable` for a constant feature, `isAbstract` for a variation, `isPortion`); and add elements:
  a result parameter for each instantiation and feature reference expression, a multiplicity for some
  usages, and a target feature for a feature chain's source. On the library they add 16,510 elements (to
  109,848) and 12,972 known references.
- **Which post-processor:** the factories map an element to one through EMF's generated switch
  (`SysMLSwitch`), which tries the class's cases in a generated order, not the nearest superclass first: a
  `SuccessionAsUsage` gets `Usage`'s post-processor, and in a KerML file an action would get `Step`'s.
  The generator now emits each class's order (`Metamodel.switchOrder`), and a test checks the choice for
  every class against the pilot's factories.
- **Redefinitions:** the pilot's implementation classes store a redefined feature in the one that
  redefines it: setting a feature typing's `general` sets its `type`, a cross subsetting's
  `subsettedFeature` is its `crossedFeature`, and a requirement's `declaredShortName` is its `reqId`. Where
  a derived feature redefines it (a usage's `isVariable`, an owning membership's `memberName`), nothing is
  stored. The generator reads the ecore's `redefines` annotations (51 involve stored features) into the
  class table: `storedFeature(class, feature)` gives where a class stores a feature, `featureId` follows
  it (so the builder needs no `reqId` hook), and the accessors of redefined features read through it.
- **Changes to a built file** go through `ElementFileEditor` (`hamr-sysml-kerml`): values set replace the
  file's in place, new elements are appended to their container's children, and the file is frozen again,
  in pre-order, as the pilot's `eAllContents` lists it. The elements added are not post-processed. The
  pilot's iterator visits some of them (those added below an element it has not reached), but their
  post-processors change nothing.
- **Result:** after post-processing, all elements match the pilot's in structure, values and where they
  are written, references (known targets included) and positions: library 109,848, KerML examples 8,802, SysML examples 67,726,
  HAMR's models 43,491 and 88,793 (318,660 in all). Nothing needed fixing after the first comparison.
- **Speed** (library, medians after warm-up, machine quiet): post-processing 206 ms single-threaded (347 ms
  before two changes: the string functions count, then fill an array of that size, in `while` loops, since
  `slice` and `for` copy character by character through closures; and the editor writes the changed file's
  arrays directly instead of replaying them through `ElementFileBuilder.freeze`). Parsing, building and
  post-processing in parallel: 105 ms (70 ms without post-processing). The pilot loads the library,
  post-processing included, in about 266 ms single-threaded. What remains: writing the file 30%, comment
  bodies 11%, the rest spread; for step 5.

*Step 5, loading in parallel and caching (2026-12-18).* `Loader` (`hamr-sysml-pilot`, JVM) loads files as
the pilot does before resolving: parsed, built and post-processed, the files in parallel (`mParMapCores`, the
largest first), each giving its elements or, with errors, its messages. `FileCache` (`hamr-sysml-kerml`) keeps
the files that loaded without any message, by language and content: a file is built once for its content,
whatever its URI (also when one call has the same content twice), and a cached file is returned with the URI
asked for. A file with errors or warnings is loaded again, for each of its URIs, so that it reports them. The cache is in memory, for a process that loads models more than once
(the server, the IVE); keeping it on disk, and the prebuilt library (D4), come with the resolver.

- **Speed** (library, 94 files, machine not quiet): on 16 cores about 110 ms, on one core about 650 ms; from
  the cache under 0.1 ms. The largest file alone takes 60 ms (`ISQElectromagnetism`, 115,000 characters), so
  in parallel the files cannot load in less. Reading a node's children now traces the accepting path back
  through the DFA's moves instead of building a path for every item, and each DFA state has a table from child
  symbol to transition; neither changed the time much: what remains is Slang's cost per node (sequence
  access, boxed integers, small arrays), spread over the builder.

**Checking against the pilot.** `PilotDump` lists every element at two points: right after parsing (what
the builder makes), and, with `--post`, after loading each file as a resource on its own, which runs the
post-processors. The second listing checks that nothing was resolved (one resource in the set, no errors,
each reference that is not a known target is a proxy with its node) and lists references by the stored
features' values, a known target as a `K` line with the target's index. EMF's resolving lists resolve a
proxy on `get`, so the listing reads them through `basicList`. The listing gives each element's class,
container, containing feature and index, position, the values EMF considers set, and its references.
Both listings also say where the source writes each attribute (`W` lines: the nodes
`NodeModelUtils.findNodesForFeature` gives, which is how a post-processor asks whether `isComposite` was
written); they are compared with the positions of HAMR's values (the pilot's `isReference` is HAMR's
`isComposite`, through the hook). Derived properties are not read. `PilotCompareTest` compares both listings
with `Builder.build` and `Builder.load` on the standard library, the pilot's examples and the HAMR models.

**Order of work:** (1) the parse tree conversion, and the speed of parsing, converting and building;
(2) the generator, with the creation protocol, the write hooks, the initialization table and the
value converters; (3) the listing after parsing, and its comparison; (4) the elements added after
parsing, and the second listing; (5) parallel building and caching.

**Risks.** Pilot behavior that is in neither the grammar nor the metamodel: setting delegates, list
classes, constructors and post-processors. The hooks and the initialization table come from reading
that code, and the two listings are what catch anything missed. Code the corpora do not exercise is
checked less: a post-processor's branch that no file reaches matches the pilot only by reading.

### Phase 2 plan (accepted 2026-12-19)

Phase 2 resolves every reference as the pilot does. It is done when every reference in the standard
library, the pilot's examples and the HAMR models resolves to the same element as in the pilot (for each
order of the files, as the pilot does in that order); the `scope`
and `linkedName` Xpect tests pass; and speed and memory are measured and acceptable (Phases). The code is the
inventory's phase 2 (752 methods, 5,802 lines) and more (below), in `hamr-sysml-pilot` (EPL), with the
pilot's names and structure (D3). Revised after a Codex review (round 9).

**How the pilot resolves** (read from the 2026-10 sources). Validating a resource first transforms it, then
resolves its proxies (`KerMLResourceValidator.resolveProxies`, after clearing the resource's unresolvable URI
fragments):

- **Transformation** (`ElementUtil.transformAll`) runs the adapter `doTransform` of each element once (22
  adapters override it), from the root down through owned relationships to their owned related elements; the
  relationships themselves are not transformed there. A type computes its implied general types
  (`ImplicitGeneralizationMap`: library types by qualified name) and drops those a declared specialization
  makes unnecessary; a feature computes its featuring type, its value's binding connector and its
  redefinitions. Most of this stays in the adapters, outside the model's contents: implied general types,
  binding connectors (separate lists in `TypeAdapter`), elements given a context by `VirtualContainer`
  without being contained. **But some transformations change the model itself:** a transition usage inserts a
  membership at the front of its relationships, or fills in an existing membership's element, and adds a
  contained transition-link feature (`TransitionUsageAdapter`); a flow end's feature gets a direction
  (`FlowEndAdapter`). Transformation already resolves names: library types, redefined features.
- **Resolution** then reads every stored reference in content order, which resolves its proxy:
  `KerMLScopeProvider.getScope` picks where the search starts, and `KerMLScope.resolve` searches owned
  memberships, inherited ones (`gen`), imports (`imp`), enclosing namespaces, and the global scope. Ordinary
  lookups can also add members to the model.
- **The library** is found three ways: the global scope starts from exported single-segment names, then looks
  inside namespaces (`KerMLGlobalScopeProvider`); implied library types are fetched by full qualified name
  from the exported objects (`KerMLLibraryProvider`); and the library's `.index.json` prunes a search before
  it looks at a library namespace's members, inheritance or imports (`KerMLScope.resolve`,
  `LibraryNamespaces.canContainMember`).
- **Link states and cycles:** a resolved link replaces its proxy; a failed one is recorded as an unresolvable
  URI fragment until the validator clears them; Xtext detects cyclic resolution of one reference, separately
  from the scope provider's set of visited elements (F4, rule 5), but only past 100 nested resolutions
  (`cyclicLinkingDectectionCounterLimit`): below that, a reference read while it is being resolved is resolved
  again inside its first resolution, and the scope provider's visited elements end the recursion (as in
  `SelfLink::thisThing`'s `crosses sameThing.self`, found while the library is transformed). Adapter caches are cleared by their own
  rules, and reading some derived properties recomputes (`getAllRedefinedFeatures`, implicit general types).

**The port's structure** (D2):

- **Ids:** an element is (file, index), packed into one `Z`; files numbered in load order, the library first,
  in a fixed range.
- **The resolver** is one `@record` passed as a parameter. It holds what the pilot keeps in proxies, adapters
  and changed model state: per reference, its link state (resolved target, failed, being resolved); per
  element, whether it is transformed and its caches, with the pilot's invalidation rules; elements created by
  resolution, each with an id, the rule and adapter slot that made it, and whether it is contained in the model
  or only held by an adapter; and an **overlay of changes to loaded elements**: containment edits in order
  (insertions at a position included), attribute values set, references set. Every accessor reads the files
  through the overlay. Held structure (implied specializations, binding connectors) never becomes owned
  relationships by accident.
- **Ported in the pilot's shape:** a Slang object per adapter and utility class, whose methods take the
  resolver and an element id; derived properties as functions of the same; lazy resolution as "resolve on first
  read", with the pilot's link states.
- **Properties read by name:** the evaluator gets any metamodel property by name (`ModelLevelExpressionEvaluator`),
  so the port needs a registry from property names to stored features and to the derived properties it ports,
  and an error for a property it does not port. Methods the inventory put in phase 4 can also be reached during
  resolution; they are ported when the comparison reaches them.

**Order of work.** Each step has named fixtures that must match and must keep matching (a regression fails the
build); aggregate counts are reported besides.

1. **The oracle.** `PilotDump --resolve`: one resource set with the library and the files; before anything is
   transformed, every element of every resource, the library included, gets its post-processing index; then
   each resource is transformed and resolved as the validator does before its checks, with the library index
   as the pilot configures it. The listing is a **passive snapshot**: references read without resolving,
   adapter fields read without computing. It gives each reference's state and target, with elements identified
   by their baseline index, or, for elements created by resolution, by the element (baseline index) and adapter
   slot or rule that made them and a path inside what it made; contained additions, attribute changes and moved
   positions of loaded elements; and per type its implied general types by kind, binding connectors and their
   contents, per feature its featuring types and computed redefinitions. Derived properties that compute are
   compared separately, read in a fixed order after the snapshot. A third comparison in `PilotCompareTest` reads
   it; an Xpect runner checks `scope` and `linkedName`.
   *Done (2026-12-19), as `PilotResolve.java` in the archive's `layout/` folder (a tool of its own rather than
   a PilotDump mode).* Each set is resolved by a new `SysMLInteractive`, which loads the library as the pilot's
   tools do (with `.index.json`): the library alone, and each model directory as hamr-codegen's pilot check
   finds them, loaded with the AADL libraries (hamr-sysml-frontend's copy of `sysml-aadl-libraries`, the commit
   the check uses). The validator's `resolveProxies` is called directly. Attribute values are read from the
   implementation's fields (with `eIsSet`, which for a stored attribute only compares the field), references
   without resolving, adapter slots from their fields; everything is captured before anything is printed, and
   taking the snapshot in the opposite order gives the same listing, as do repeated runs. Detached graphs (in
   `VirtualContainer`) are identified by the adapter slot they were found in and a path inside. Every target is
   identified. The baseline numbering equals the post-processing listing's on every library element.

   | Set | Sets | Elements now | References | Unresolved | Implied general types | Detached graphs |
   |---|---|---|---|---|---|---|
   | Library | 1 | 227,409 (with detached) | 80,937 | 0 | 94,081 | 14,720 |
   | KerML examples | 12 | 13,777 | 5,457 | 0 | 5,226 | 702 |
   | SysML examples | 83 | 145,021 | 61,553 | 221 | 58,459 | 12,670 |
   | Code generator models | 57 | 59,363 | 37,703 | 0 | 19,251 | 6,365 |
   | Front end models | 118 | 174,932 | 78,245 | 221 | 68,441 | 15,147 |

   The 221 unresolved references are in the pilot's own examples (the front end's models include a copy of
   them). Resolving the library added two contained elements (a transition's link feature, in `Actions.sysml`).
   An early version of the tool listed 875 more implied general types on the library than the final one; the
   cause was not found, and the final version gives the same listing on every run. The comparison test and the
   Xpect runner are written with the first resolver code (step 3), when there is something to compare.
2. **Model access and the resolver's foundation:** ids across files, the overlay and every accessor through it,
   link states and both kinds of cycle detection, caches with their invalidation, the three library mechanisms
   (with the index; turning pruning off needs evidence that nothing else changes), and the property registry.
3. **Lookup without inheritance:** owned memberships, aliases, imports (namespace, membership, recursive,
   `all`, visibility), enclosing namespaces, the global scope, qualified names and shadowing.
4. **Inheritance and redefinition:** supertypes (specializations, conjugation, feature chains), inherited
   memberships and visibility, redefinition, effective names (`TypeAdapter`, `TypeUtil`, `FeatureAdapter`,
   `FeatureUtil`, `UsageUtil`).
5. **Transformation:** `ImplicitGeneralizationMap` and the 22 `doTransform`s, with their model changes.
   *Known differences*, in models with unresolved names only (HAMR rejects them): the pilot keeps each unresolved
   reference as a proxy of its own, as an implied general type and as a featuring type; the port has one
   `Resolver.Proxy`, which it does not keep as an implied general type, so two unresolved featuring types of a
   feature become one. The pilot finds library types from an element's closest element in a resource (through
   `VirtualContainer` for a detached one); the port looks them up in the resolver's one library, which gives the
   same types while the library has one provider.
6. **Expressions and evaluation** that resolution needs: an expression's result namespace, package filters
   and semantic metadata, the evaluator functions they use, and the derived properties filters read by name.
   *Known differences:* the pilot binds an argument of an expression it evaluates (`collect`, `select`) by moving the
   argument into a new feature value, which takes a literal of the model out of the model (a pilot bug); the port
   binds it where it is. The port's evaluator keeps one true and one false literal per resolver rather than a new
   one per result (nothing observes a literal's identity, and filters are checked for every member). A property read
   by name is a stored one or `name`, `shortName`, `qualifiedName`; another is an evaluation error. An unresolved
   name evaluates to nothing (the pilot evaluates its proxy, with the same outcome for filters and base types).
7. **Order and speed:** the pilot's order (transform each resource, then resolve it); each order of the files
   matches the pilot run in that same order, and where the pilot's results depend on the order it is recorded
   here; speed and memory on the three sets.

   **Orders (2026-12-20).** PilotResolve lists every set with its files loaded and resolved in reverse and in a
   shuffled order (`-Dload`, `-Dresolve`); `ResolveOrderTest` resolves the same sets in the same orders and
   compares, as `ResolveCompareTest` does for sorted order. The port matches in every order as in sorted order
   (the same 43 implied-type and 8 featuring-type differences in the SysML and front-end sets, all involving
   unresolved names). The pilot's results depend on the order in two ways:
   - which lazily computed caches exist when it is listed: a feature chain's default `Base::things` subsetting
     and some created elements' implicit featuring types (a few dozen entries per set; no other result changes).
     The port follows the pilot here, so the floors differ slightly by order;
   - which failed links are tried again. Xtext keeps a resource's unresolvable proxies in the resource's cache,
     which any change to the resource's contents evicts. A link that failed while another file was being
     resolved is thus tried again once its own file changes, which its own transformation can do before or after
     the link is needed. In `AHFNorwayTopics.sysml` (the pilot's Arrowhead example), `:>> address` keeps an
     implied `Base::things` subsetting in sorted order and not in reverse order. The port now counts each file's
     changes (`Model.changes`) and tries a failed link again once its file has changed (`Resolver.link`); before,
     it matched only in sorted order. Recorded as a pilot issue (results depend on the validation order).

   **Speed and memory (2026-12-20, one run each on an otherwise idle machine; JVM, -Xmx8g).** The pilot's
   transform-and-resolve time per set (PilotResolve, summed over the set's model directories) and the most heap
   in use after a set (after a GC); the port's resolve time (`Resolver.create` and `resolveFile`, as
   ResolveCompareTest times it with KERML_RESOLVE_BENCH=1):

   | Set | pilot | port | pilot heap |
   |---|---|---|---|
   | library | 4.4 s | 36.1 s | 222 MiB |
   | KerML examples | 1.0 s | 3.7 s | 154 MiB |
   | SysML examples | 8.0 s | 40.0 s | 166 MiB |
   | HAMR code generator models | 6.1 s | 24.2 s | 159 MiB |
   | HAMR front end models | 9.2 s | 52.9 s | 173 MiB |

   The port was 4 to 8 times slower. A CPU profile of the library (async-profiler) put 45% of the port's time in
   Slang's immutable `HashMap` and `HashSet`, whose `+` copies the bucket array: inserting one entry into a
   large map costs as much as the map, so a map filled one entry at a time costs quadratic time (`HashMap.++`
   too: it adds one entry at a time).

   **Speed, first round (2026-12-21).** Changes, each measured and profiled again:
   - What is kept by element or reference number (the resolver's caches and sets, the model's edits) is in
     `IdMap` and `IdSet` (hamr-sysml-kerml): arrays indexed by the number in chunks of 1024, made when first
     written, updated in place. Assigning an array held in a local makes Slang copy it (`helper.assignMut`) and
     `MS.++` copies element by element, so the arrays are never copied. (`MS.++` on an empty `MSZ[B]` fails:
     it applies the other array's boxer to the empty one.)
   - The export maps (`Resolver.exportsOf`, `exportedElement`) are built by `HashMapBuilder`, which fills
     `HashMap`'s buckets in place and hands them to an immutable `HashMap` in linear time.
   - `Model` keeps each loaded element's file and class in flat arrays (no binary search), reads a feature's
     children as one range (they are grouped by feature), and caches the children by feature, and lists
     computed from them alone (`Model.childDerived`: `Derived.ownedRelationshipsOf`, the owned relationships of
     a class), until a child is inserted.
   - Tables by class: `Adapters.adapterIsTable`, `Adapters.adapterParent`, `Derived.memberFeatureClasses`,
     `Initialization.defaults` (class and feature); `Resolver.inLibrary` (per file; the URI was split on every
     lookup); `Inheritance.addAllUnique` is linear (the resolver's scratch set).

   | Set | pilot | port before | port now |
   |---|---|---|---|
   | library | 4.4 s | 36.1 s | 8.8 s |
   | KerML examples | 1.0 s | 3.7 s | 1.3 s |
   | SysML examples | 8.0 s | 40.0 s | 13.7 s |
   | HAMR code generator models | 6.1 s | 24.2 s | 7.8 s |
   | HAMR front end models | 9.2 s | 52.9 s | 16.7 s |

   The port is now 1.3 to 2 times slower, and no immutable collection is hot. The profile is spread over the
   basic accessors (`Model.classOf`, `ClassTable.isSubclass`, `Model.value`, `ElementFile.valueIndex`), each
   paying for Slang's `Z` (arbitrary precision: every operation allocates) and boxed array reads; so further
   gains come from calling them less. With every set resolved twice first (KERML_RESOLVE_WARMUP=2), the times
   drop by 5 to 10% only (library 8.3 s, SysML 14.6 s before the last change): JIT warm-up is not the gap,
   though the C2 compiler uses about as much CPU as resolution on other cores. The pilot's times are cold (one
   JVM per listing). The port's heap (ResolveCompareTest's measurement) includes the test's parsed listing, so
   it is not yet compared with the pilot's.

   The resolver is to serve a language server (VS Code) as well as the batch front end: a long-lived process,
   where the library is resolved once and shared and an edit re-resolves its file and what depends on it.
   Next: the library resolved once (below), which every set now repeats in part; then fewer calls to the
   basic accessors. The mutable structures (`IdMap`, `IdSet`, `HashMapBuilder`) are small enough to be given
   contracts and proved with Logika.

   **Speed, second round (2026-12-21).** After Codex's review (round 15), each change measured and profiled:
   - Fixes from the review: `Inheritance.addAllUnique` decided by list sizes whether to search (its test
     `acc.size * xs.size <= 64` held whenever acc was empty, leaving `typesOf` quadratic), and the loops that
     added one element at a time now collect and add once; `IdMap` and `IdSet` never hold a negative number
     (reading one finds nothing; putting one halts).
   - The library prepared once (`Prepared`, hamr-sysml-kerml; `PreparedLibrary`, hamr-sysml-pilot): every set
     of a listing begins with the same 94 library files, and each set recomputed their tables (each element's
     file and class, each reference's owner and feature, about 8% of the time) and their exported names
     (`exportedElement`'s index and `exportsOf`, about 7%). `Model.createAfter` shares the library's tables and
     computes the set's own; `Resolver.createWith` reads the library's names from it while no declared name
     of a library element has been set or cleared (`Resolver.libNamesValid`, from `Model.libValueEdited`; it
     happens only when the library's own files are resolved, a transition's payload parameter taking its
     accepter parameter's name), and otherwise builds them as before. This is the shape a language server and a
     library shipped in `sireum.jar` need: the library's files and what is computed from them alone, prepared
     once.
   - A return from the body of a `for` loop compiles to a Scala non-local return, an exception; where the JIT
     does not inline the loop it is thrown and caught, and it took 11% of resolution (`Model.childrenOf`'s cache
     lookup alone 8%). The hot loops are `while` loops now (`Model`'s reads of edits and caches,
     `ElementFile.firstChildOf`, `Implied.kindIndex`, `Implied.libraryType`). The runtime's `ISZOps.contains`
     and `indexOf` have the same form.
   - `.toZ` on an `S32` goes through `BigInt`; `conversions.S32.toZ` does not. The model's reads use the
     latter (a quarter of `Model.classOf`'s time).
   - `Resolver.refValue` reads a loaded element's first reference in its file in place, without the two
     lists `refsOf` and `refNumbers` made; library names are parsed and looked up once
     (`Resolver.exportedByName`); `Naming`'s dispatch for effective names is a table by class
     (`Naming.nameClasses`); `Scopes.checkElementName` compares a member's name with the target's segment
     before making its qualified name; the features all redefined features are lists, not `HashSet`s (short
     lists, whose elements a `HashSet` gathers from its buckets), and `removeRedefinedFeatures` checks them
     with the scratch set.

   | Set | pilot | first round | now |
   |---|---|---|---|
   | library | 4.4 s | 8.8 s | 6.4 s |
   | KerML examples | 1.0 s | 1.3 s | 0.9 s |
   | SysML examples | 8.0 s | 13.7 s | 7.9 s |
   | HAMR code generator models | 6.1 s | 7.8 s | 4.0 s |
   | HAMR front end models | 9.2 s | 16.7 s | 9.1 s |

   The port now matches or beats the pilot except on the library (1.5 times). These times were taken while
   another process used several cores (load average 5 to 8), so they are high if anything; the CPU profile
   under `resolveFile` fell from 22,165 samples to 13,725. The profile is again spread over the basic accessors
   (`Model.classOf` 9%, `IdMap.get` 5%, `Model.value`, `ElementFile.valueIndex`, `ClassTable.isSubclass` 4%
   each). Next: fewer calls to them (per-feature value index, Codex's item 3), the library resolved once
   (below), and parallel sets.

   **Speed, third round (2026-12-22).** Each change measured twice and profiled:
   - Sireum's runtime (commit `d4fbfe58`): `IS.atZ` and `MS.atZ` checked bounds with `assert(0 <= i && i <
     length, ...)`, whose `&&` and message are closures, and indexing was 41% of the resolver's samples. For an
     index and a length held as `Long`s, the bounds are now checked on longs and `IdentityBoxer`'s `Object[]` is
     read directly; anything else takes the original code. Four Codex reviews narrowed it to this (making
     primitive elements without boxing changed behavior for boxer subclasses on the JVM) and compared it with
     the original in 2,520 cases. 11 to 22% faster, depending on the set.
   - The timer, reconciled: ResolveCompareTest's resolve time is setup (the files kept, the prepared library,
     `Resolver.createWith`, and in the first set the library index's JSON, 0.45 s) plus the `resolveFile` calls,
     each now reported as wall and thread CPU time. The pilot's time (PilotResolve) covers only its
     `resolveProxies` loop, after the library and its index are loaded: the comparable number is ours for
     `resolveFile`. Off-CPU time during it is about 0.14 s (GC 0.12 s); safepoints total 0.2 s in the run.
   - Reading a primitive from a sequence boxes it (`S32`, `B`; `Z`s through `Z`'s boxer), while a sequence of
     `@datatype`s is read directly. The hot tables now hold shared objects: each element's file and class as a
     `Num` (one per file and class, in `Prepared`), `ClassTable`'s subclass relation and stored features as rows
     by class (`isARows` of `Truth`, `storedRows` of `Num`): `isSubclass(c, d)` is `isARows(c)(d).value`,
     without boxing or `c * n + d`.
   - `DenseIdMap` and `DenseIdSet` (one array indexed by the number, no chunks: `IdMap`'s chunk and offset
     are a division and a remainder per access, each a new `Z`) for the maps read most: `Model.childCache`,
     `Resolver.implied` and `Resolver.visited`.
   - Columns (`Prepared.columns`): each element's first value for the features read most (declaredName,
     declaredShortName, both visibilities, direction, isEnd), filled in one pass over the values; `Model.value`
     reads them instead of scanning the element's values. The largest gain of the round.
   - Rejected: a runtime cache of small `Z` values (sharing them changes `eq` and monitor identity) and
     resolving a set's files in parallel (the transformations' order matters).

   Time in `resolveFile` (setup in parentheses: the library's includes the index JSON, 0.45 s):

   | Set | pilot | second round | now |
   |---|---|---|---|
   | library | 4.4 s | 6.4 s | 4.35 s (0.60 s) |
   | KerML examples | 1.0 s | 0.9 s | 0.63 s (0.04 s) |
   | SysML examples | 8.0 s | 7.9 s | 6.1 s (0.13 s) |
   | HAMR code generator models | 6.1 s | 4.0 s | 3.1 s (0.11 s) |
   | HAMR front end models | 9.2 s | 9.1 s | 7.1 s (0.23 s) |

   The port now beats the pilot on every set, the library included (cold JVM in both). Making each basic read
   cheaper is giving less and less: the profile is led by whole algorithms, `Connectors.computeValueConnector`
   (half the library's time, inclusive), `Transform.specializes` (30%) and
   `removeUnnecessaryImplicitGeneralTypes` (28%), which recompute general types (`supertypesOf`, implied
   general types) at every step of a search. The pilot does too, with cheap EMF reads; fewer such calls, with
   the pilot's results, are the next lever. Codex's review of the remaining options: `codex-r20-review.md`
   in the archive.

   **Speed, fourth round (2026-12-24).** `Inheritance.generalTypesOf` keeps a type's general types
   (`Resolver.generalTypes`) with a per-element stamp (`Model.stamps`: children inserted, references set,
   implied state changed), once they are settled: every general type and chaining feature resolved, every owned
   specialization's specific resolved when it was read, and the implied ones computed so that computing them
   again does nothing. Two Codex reviews found a failed specific that could resolve later without changing the
   stamp, first between calls and then within one; `InheritanceTest` has both. Results are the same in every
   comparison; `resolveFile` CPU time fell 9% (four alternating runs each). After it the library's profile has
   no algorithm that leads: the inclusive leaders overlap through lazy transforms (`computeValueConnector` runs
   once per feature; its time is other elements' transforms), and the leaves are the model's accessors and
   Slang's boxing (about 30%). Rejected: `ZSet` as an open-addressing table in `MSZ` (1.5% slower: its cost is
   the boxers' reads and writes, not `HashSet`'s copying). The next gains are listed in the archive's
   `speed-options.md`: the library resolved once (below), unboxed storage for the model, the same in Sireum's
   runtime.

   | Set | pilot | third round | now |
   |---|---|---|---|
   | library | 4.4 s | 4.35 s | 3.96 s |
   | KerML examples | 1.0 s | 0.63 s | 0.53 s |
   | SysML examples | 8.0 s | 6.1 s | 5.52 s |
   | HAMR code generator models | 6.1 s | 3.1 s | 2.89 s |
   | HAMR front end models | 9.2 s | 7.1 s | 6.33 s |

   Memory: the heap in use after a GC with the set alive, as PilotResolve's `-Dheap=true` prints it, for the same
   two sets (`ResolveHeapTest` with `KERML_RESOLVE_HEAP`, without the comparison's listings; it also prints what
   the set itself holds, the difference from before loading). Each JVM's own use is included: the port's test
   JVM holds 70 to 87 MiB before loading.

   | Set | pilot | port | held by the set (port) |
   |---|---|---|---|
   | standard library, every file resolved | 222 MiB | 306 MiB | 237 MiB (the model 34 MiB) |
   | library, AADL libraries and the front end's `sysml-isolette` | 154 MiB | 118 MiB | 32 MiB |

   The fully resolved library takes about 1.4 times the pilot's heap (its 252,639 elements, with those
   resolution creates, and the resolver's caches); a model with the library as it needs it takes less. Speed
   comes first (D11); the library resolved once (below) would hold the first only once.

**Phase 2 status (2026-12-24).** Against "done when":

- *Every reference resolves as in the pilot, in each order.* The standard library, the KerML and SysML
  examples, the code generator's and front end's models, the hand-written and evaluation models and
  loonwerks' SysML-CASE match in sorted, reverse and shuffled order, but for 23 front end references in the one
  file HAMR does not load (the pilot's parser-negative test). Implied general types, featuring types, binding
  connectors and created elements' references differ only where the pilot keeps unresolved names as proxies
  (43 elements in the SysML examples and their copy in the front end's models; step 7). The listings for
  the code generator's and front end's models were made again after those models moved to the AADL working
  group's library (`layout/dumps/pre-stage3-2026-12-23/` keeps the old ones).
- *The `scope` and `linkedName` Xpect tests pass.* `XpectResolveTest` sets each test up as the pilot's Xpect
  runner does and runs its 236 `scope` and 194 `linkedName` statements on the port (`scope` lists through
  `Scopes.allElements`, the port of Xtext's `getAllElements` with KerMLScope's shadowing and KerMLGlobalScope's
  listing). All pass with the lexer fix below; without it, 4 statements of `VisibilityTests_Import_Scope_0`
  fail. The cause is `hamr-sysml-parser`'s line note, `'//' ~'*' ...`, written by its `regen.cmd`: the
  character after `//` may be a line break, so an empty note `//` also takes the next line. The fix,
  `'//' (~('\n' | '\r' | '*') ...)`, keeps `//*` for block notes; it is regenerated, and waits to be released.
  None of HAMR's models has code after an empty `//` (their empty notes are followed by comments or blank
  lines), but any model could. The exclusion of `*` was there before; where it makes HAMR read a file unlike
  the pilot (whose ANTLR 3 lexer was probed) is listed in `regen.cmd`: `//* ok */` followed by more on its line
  (one line note in the pilot), `//*` at the end of the file, and an unterminated `//*`. The runner asks each
  scope as XpectCheck does: listed first, then the listed names looked up in the same scope, whose frames keep
  what the listing left (`Scopes.searchesFor`, `getSingleElementIn`; a test has Codex's case where this
  matters); a `linkedName` on a reference with many values fails, as XpectCheck's cast does.
- *Speed and memory are measured and acceptable.* Faster than the pilot on every set; memory as above, more
  than the pilot for the fully resolved library and less for a model.

Also found, not fixed: `SysMLv2.g4`'s regular comment, `'/*' ~'{' .*? '*/'` (`regen.cmd`, so that `/*{` is
left to GUMBO blocks), takes the `*` of an empty comment `/**/` as its character, and so runs to the next
`*/`, swallowing what is between. No SysML file of the library, the examples or HAMR's models has `/**/`;
the old front end shares the lexer. To be fixed with the parser's next release, with probes as for the line
note.

**The library, resolved once.** Reusing a resolved library across models (D4, D11) needs a contract: an
immutable baseline (the library's files, links and caches as resolved on its own) and resolver-local state for
everything a model's resolution adds or changes in library elements' caches. It is accepted only after runs
with a fresh library and with the reused one give the same results, over consecutive models and file orders.

**Risks.** Order dependence and caches (step 7 shows where). Speed: building showed Slang's cost per element
access, and resolution reads far more; the resolver's tables are arrays indexed by element where they can be.
Steps 3 to 6 depend on each other (a lookup can need an implied specialization), so a step's fixtures are
chosen to need only what is done. The overlay must be read everywhere the files are; a missed accessor reads
the model before transformation.

## Risks

- **The port is larger than it first looked:** about 8,600 lines of code, plus work that has no line
  count, above all building the model from parse trees (F4). Phase 0 ends with a decision on whether to
  go on, based on that list.
- **Subtle differences from the pilot.** Lookup, inheritance and implied specialization depend on
  each other, and the order of resolution can matter. Comparing against the pilot (Testing, 2) is
  the main defense.
- **A moving target.** The pilot is released every month or two. Stay on 2026-10 until the port is done,
  then update deliberately, together with `hamr-sysml-parser`.
- **The parser update** turned out to be small. `SysMLAstBuilder` compiles unchanged against the parser
  regenerated from 2026-10, and all 399 front-end tests pass.
- **More implied structure than HAMR needs.** The real library gives every part many inherited
  features from `Parts`, `Items` and `Objects`. The translation must not pass these on to AIR.
- **Losing rules that only the old code records.** `Instantiate` has special cases that may not all be
  covered by tests. Read it through while writing the new translation, and add a test for each rule
  that has none.
- **Users' models stop working.** Models outside our repositories can contain the F5 idioms. Announce
  the change, and give errors that say how to fix the model (D6).
- **Existing models can change meaning**, where a name binds to a different declaration (D6).

## Open questions

- **Q1.** Resolved: the ported files are public, under EPL-2.0 (D9).
- **Q2.** Resolved: port to Slang (option B).
- **Q3.** Resolved: no exceptions; invalid models are fixed (D6).
- **Q4.** Resolved: 2026-10.
- **Q5.** Resolved: the new model has its own expressions (D8).
- **Q6.** Resolved: AADL models stay in SysML v2; KerML files declare things they use (D10).
- **Q7.** Resolved: the new model replaces `SysmlAst` (D0).
- **Q8.** Are the rules in D10 right for KerML data types? In particular, should `ScalarValues` types be
  errors, or map to default sizes? And besides data types, should users be able to declare their own
  functions in KerML and call them from GUMBO?
- **Q9.** How does an event port give its direction inside the port? The AADL library's `EventPort` has
  no payload to redefine; a feature for it, declared `inout` (so that the pilot requires a direction
  where it is redefined), would let event ports follow the same rule as data ports (D6) and fill the
  same gap in the AADL working group's library, whose examples leave event-port directions out. Best
  agreed with the working group.
- **Q10.** Native GUMBO (D8): which form (loonwerks' `SysML-CASE` metadata form is the most developed),
  agreed with whom, and when the embedded form becomes deprecated.

## Model fixes needed

Done on 2026-12-17 (INSPECTA-models `bf48ba45`, hamr-codegen-test `bb42ae24`), except fix B in
`GumboC/sysml`, which is only in unpublished work. These are all the changes the HAMR test models needed
for the pilot to report no errors: 57 lines in 21 files. Their AIR changes only in positions, and no
generated code changes. Line numbers are as of 2026-12-16. Since then, the port-direction rule (D6)
removed the direction before `port` from 258 data and event-data ports; with it, fix D's `out` on the
redefinition is no longer needed, though the pilot accepts it.

| Fix | Change | Note |
|---|---|---|
| A | qualify the type with its package: `part x: Pkg::x;` | |
| B | `attribute mode: Mode;` instead of `part mode: Mode;` | can move the field to the end of its struct, so expected results change and need approval |
| C | `constraint` instead of `constraint def` | |
| D | `out port :>> speed` instead of `port :>> speed` | |

**`loonwerks/INSPECTA-models`**, under `micro-examples/microkit/`:

| Model | File | Lines (fix) |
|---|---|---|
| `aadl_port_types/data/array/sysml` | `data_1_prod_2_cons_array.sysml` | 80, 81, 82 (A) |
| `aadl_port_types/data/base_type/sysml` | `data_1_prod_2_cons_base_type.sysml` | 66, 67, 68 (A) |
| `aadl_port_types/data/struct/sysml` | `data_1_prod_2_cons_struct.sysml` | 80, 81, 82 (A) |
| `aadl_port_types/event/sysml` | `event_2_prod_2_cons.sysml` | 93, 94, 95, 96 (A) |
| `aadl_port_types/event/sysml_rust` | `event_2_prod_2_cons.sysml` | 105, 106, 107, 108 (A) |
| `aadl_port_types/event_data/array/sysml` | `event_data_2_prod_2_cons_array.sysml` | 107, 108, 109, 110 (A) |
| `aadl_port_types/event_data/base_type/sysml` | `event_data_2_prod_2_cons_base_type.sysml` | 93, 94, 95, 96 (A) |
| `aadl_port_types/event_data/struct/sysml` | `event_data_2_prod_2_cons_struct.sysml` | 107, 108, 109, 110 (A) |
| `gumbo-verus/pure_event_port/sysml` | `pure_event_port.sysml` | 121, 122 (A) |
| `gumbo-verus/structs_arrays/sysml` | `Gumbo_Structs_Arrays.sysml` | 199 (C) |
| `port_queues/event_data_array/sysml` | `event_data_array_port_queues.sysml` | 111, 112, 113, 114 (A) |
| `port_queues/event_data_base_types/sysml` | `event_data_base_types_port_queues.sysml` | 93, 94, 95, 96 (A) |
| `port_queues/event_data_struct/sysml` | `event_data_struct_port_queues.sysml` | 111, 112, 113, 114 (A) |
| `vest/sysml` | `vest_1prod_1cons.sysml` | 78, 79 (A) |
| `vms/data/receiver/sysml` | `vmR_data.sysml` | 59, 61, 62 (A) |

**`sireum/hamr-codegen-test`**, under `resources/models/`:

| Model | File | Lines (fix) |
|---|---|---|
| `GumboC/sysml` | `GumboC.sysml` | 18 (B) |
| `GumboLibrary/sysml` | `Gumbo_Structs_Arrays.sysml` | 197 (C) |
| `Ros2/turtle-control-logging` | `TurtleControl_Logging.sysml` | 78 (D) |
| `Ros2/turtle-control-naming` | `TurtleControl_Naming.sysml` | 91 (D) |
| `SharedMemorySafety/sysml` | `SharedMemorySafety.sysml` | 111, 112 (A); 16 (B) |
| `SystemTesting/injection/sysml` | `SystemTestingInjection.sysml` | 29 (B) |

Today's HAMR was run on one model for each kind of fix (F5), not on all 21. Not checked: models in
other repositories, and the three AGREE directories, which are not HAMR input.

## How the measurements were made

- **Pilot:** `jupyter-sysml-kernel-0.64.0.zip` from release 2026-10, driven through
  `SysMLInteractive.createInstance()`, `loadLibrary`, `getResource` and Xtext's
  `IResourceValidator` with `CheckMode.ALL`.
- **Source line counts:** pilot tag 2026-10, including comments and license headers.
- **Models:** every directory with `.sysml` files under
  `hamr/codegen/jvm/src/test/resources/models`, except copies of the AADL library. Each was checked
  separately, together with `sysml-aadl-libraries` at `6e26f80`. The "same name" row comes from a
  text search for `part|port|attribute X : X` in the directories with errors, so those directories
  may have other problems too.
