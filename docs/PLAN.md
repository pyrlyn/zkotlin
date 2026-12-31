# ZKotlin plan

Single source for what is done, where the numbers stand and what is left in the ZKotlin compiler
(`compiler/`, Kotlin -> LLVM IR, Kotlin/Native target) and its kotlinx library subsets.
State as of main `3ae5715` (#178) plus the `feat/kotlinx-lib-3` and `feat/kotlinx-lib-4` PRs, 2026-11-04. Update this file with every PR that changes the picture.
Polar Quest / GC status refreshed 2026-12-04 against main `b7013f8` and zgc main `eb22466`. Other sections may still reflect 2026-11-04.
Open work by priority was checked on 2026-12-31 against main `9301c37`: see [Open work](#open-work-2026-12-31).

## 1. Done

### Language
- Frontend `Lexer.kt` -> `Parser.kt` (`Ast.kt`, `Types.kt`) -> `Uses.kt` (Perceus last-use) -> `NativeBackend.kt` -> `clang -O3 -flto` + `runtime/runtime.c`.
- Top-level functions/properties, classes, interfaces with virtual dispatch, objects/companions, enums (entries, `values`/`entries`), `where` clauses, extension and member-extension properties, nullable references and boxed nullable primitives, string templates, if/when expressions, loops, lambdas, overloads, local classes and anonymous objects (incl. inside builder lambdas).
- `suspend` modifier on functions and function types (#176).
- `Nothing` / `Nothing?` as type arguments; generic constructors infer type parameters from the expected type; a captured lambda with receiver can be called as `x.f()` inside lambdas.

### Type / builder inference (PCLA)
- Builder inference through receiver function properties, local classes, anonymous objects, a local class as the builder type argument itself, identity-like generic functions, a builder passed as a lambda parameter.
- Common type of `if`/`when` branches, `listOf` elements and vararg arguments: a branch typed only by its siblings (bare `Buildee()`, `build {}`) takes their type (kt60291c); replaces the "neighbouring builder" heuristic. `listOf(bar<Char> {}, bar {})` reuses a sibling's explicit type arguments (kt35914).
- A nullable lambda result `K?` binds K (`parse { it as Int }`); casts between different representations stay well-typed in IR.
- Context-parameter functions/properties used in a builder lambda fix the receiver's type (`context(c: Controller<String>) fun findUser()`).
- Unification of two builder parameters when one is passed into the other (`emit2(get())`); `null as T` with `T = Int` throws NPE at runtime instead of failing to compile.

### Coroutines
- kotlinx.coroutines subset (#176): `runBlocking`, `coroutineScope`, `launch`, `async`/`await`, `Job`, `joinAll`, `awaitAll`, `yield`, `delay`, `Channel`, cold `Flow` with `map`/`filter`/`collect`/`toList`, single-threaded FIFO scheduler.
- CPS transform of suspend functions (landed in #176 series), so coroutines can suspend mid-body.

### Serialization
- kotlinx.serialization subset: `Json`, `JsonElement` tree, parser, `KSerializer`.
- `@Serializable` codegen: a `KSerializer` singleton per class, `X.serializer()` rewritten.

### GC / leaks
- Collectors: `epoch` is the default (Polar Quest, #161). The previous default is `perceus` (RC + synchronous cycle collector). Also selectable: `incremental` (budgeted Bacon–Rajan steps), `compact`, `rc`. Boehm is bench-only (#183) and is not a `--gc` option. Collectors come from a pinned [pyrlyn/zgc](https://github.com/pyrlyn/zgc) package.
- Cycle collection follows references held in `ArrayList` elements (#176, default + incremental) and `HashMap` values (#177).
- Fixed (#176, `ff51827`, golden tests): constructor arguments leaked when a later argument throws; leading-dot continuation line in a class body; companion `val` with a custom getter.
- Leak fixes: nullable primitive in a template, owned temp receiver when a call/`lateinit` read throws (#175), owned receiver of a throwing generic member call (#176).
- GC test runner uses a per-run temp dir (two parallel runs no longer delete each other's builds; the rc=126 flake).

### Stdlib
- ArrayList, HashMap, StringBuilder, arrays, ranges/progressions, strings, Int/Long/unsigned/Float/Double/Boolean/Char.

### Tests
- `compiler/test.sh`: golden tests under `--leak-check` (exempt: `progressions`, `throw`, `try_catch`), IR checks (`compiler/tests/ir/*.kt`, escape analysis, captured vars), bench checksums, leak and GC tests (#175).
- Golden tests: `kotlinx_coroutines`, `kotlinx_serialization`, builder-inference tests, regression tests for every leak fixed.
- `run.py --leak-check`: upstream under the leak checker (a passing test that leaks is LEAK). `compiler/tests/reference/fetch.py` re-fetches the 119 reference tests (list.txt + extra/).
- CI: `.github/workflows/compiler.yml` (macOS 15 arm64: build, test.sh, upstream, upstream --leak-check report).

### Added in feat/kotlinx-lib-4
- Leaks fixed (upstream --leak-check 3068 -> 3088/3093): inner instance made in its outer's constructor and `by this` delegates count as cycle edges; a finally block that throws over a pending result; a finally block that returns/jumps over a pending exception; `return` inside call arguments; owned `when` subjects; owned collections a `for` body returns from; a `with` receiver no longer double-released by that return path.
- Cycles through `Array<T?>` (arrays of references are lists) - test `cycles_through_arrays`; lambdas/coroutines capturing collections - `leaks_lambdas_coroutines`.
- Maps: insertion-ordered runtime map (iteration as LinkedHashMap / mutableMapOf), `for ((k, v) in m)`, `for (e in m)` with `key`/`value`, `keys`, `values`, `remove`, `clear`, `getOrPut`, `getOrElse`, `putAll`, `contains`/`in`, `containsValue`, `toMap`, `+`/`-`/`+=`/`-=`, `isEmpty`/`isNotEmpty`, `mapOf`/`mutableMapOf`/`hashMapOf`/`linkedMapOf(k to v, ...)`, `LinkedHashMap`. `m[k]` of an absent key is null (`Int?` for an `Int` value), `m[k] ?: d`, `m[k]!!` and `m[k] == null` do not box; `put` and `remove` return the old value (`map_lookup`). Keys of any type with `hashCode`/`==` (enums, data classes, Double, lists, `Any`) and values `Int?` (`map_keys`). Sets keep their elements in a map, so `in`, `add` and `remove` look them up by hash (`sets_hashed`); `emptyList()`, `emptyMap()` and `emptySet()` take their type from the expected one.
- Empty `listOf()` / `mutableMapOf()` typed by the expected type.
- A lambda in result position (`{ a -> { b -> a - b } }`, also under `if`/`when`) typed by the expected function type (golden `nested_lambda_types`).
- `enumValues<T>()`, `enumEntries<T>()`, `enumValueOf<T>(name)`, also with a reified `T` (golden `enum_functions`).
- `kotlin.math`: `hypot`, `cbrt`, `expm1`, `ln1p`, `asinh`, `acosh`, `atanh`, `ulp`, `nextUp`, `nextDown`, `withSign`; `trim`/`trimStart`/`trimEnd` with characters or a predicate, `unzip`, `elementAtOrElse`, `step`/`until`/`downTo` called as methods, library functions on an implicit receiver (`xs.apply { removeAll { … } }`) (golden `stdlib_calls`).
- `x::class` of a value typed by an interface or an open class gives its runtime class (golden `class_of_value`). Not done: such a value that can be of an anonymous class.
- Sorting: `sorted`, `sortedDescending`, `sortedBy`, `sortedByDescending`, `sortBy`, `sortByDescending`.
- `when` over a sealed class/interface without `else` (exhaustive `is` branches and object names, smart casts kept).
- `==`, `hashCode` and `toString` of values typed by an interface or a superclass use the dynamic type (`equality_dynamic_type`); maps compare, hash and print by content (`map_equality`).
- Strings: `isEmpty`, `isNotEmpty`, `indexOf(String)`, `lastIndexOf`, `contains`, `startsWith`, `endsWith`, `trim`, `isBlank`, `lowercase`/`uppercase` (ASCII), `replace`, `split(String)`, `repeat`, `lines`, `encodeToByteArray`, `ByteArray.decodeToString`. More text functions, `Char` classes (ASCII), radix conversions, correctly rounded `toDouble`/`toFloat`, `coerceIn` and the other list functions of `text_functions`; an overload that differs only in the number of arguments is the library function `kxaN_name`.
- `Comparator` (`compareBy`, `thenBy`, `naturalOrder`, `reversed`, `sortedWith`, `maxWith`, …), `buildString`/`buildList`/`buildSet`/`buildMap`, `filterIsInstance`, `as?` and `as T?` from `Any` to primitives and `String`, ordering of enum entries and `Boolean`s (golden `comparators`).
- `kotlin.math` (imported or qualified): rounding, powers, logarithms, trigonometry, `max`/`min`, `absoluteValue`, `sign`, `roundToInt`; each function is one LLVM intrinsic, so the last digit is that of the platform's libm. `mod`, `floorDiv`, `countOneBits`, `rotateLeft` and the other bit functions of `Int` and `Long` (golden `math_functions`). Missing: `hypot`, `cbrt`, `expm1`, `ln1p`, the inverse hyperbolic functions; the .NET backend has no floating-point intrinsics yet.
- `x?.let { }`, `?.also { }`, `takeIf` and `takeUnless` as values, `checkNotNull`/`requireNotNull` (with smart casts after them, as after `require(x is T)`), and an `if` or `when` with a number in one branch and `null` in another in a program that does not use `Any` otherwise (golden `scope_functions`).
- `StringBuilder`: `insert`, `replace`, `setRange`, `delete`, `deleteAt`, `deleteRange`, `set`, `reverse`, `appendRange`, `append` of several strings; the functions of `String` and iteration read its current text, a copy (golden `string_builder`).
- `ArrayDeque` (constant time at both ends, amortized) and, for lists, `add(index, x)`, `addAll(index, xs)`, `removeFirst`/`removeLast`, `fill`, `slice`, `groupingBy`, `groupBy`/`associateBy` with a value transform, `mapOf(*pairs)`, `sort` of primitive arrays (golden `array_deque`).
- `+` and `-` of lists and sets with an element or a collection, `union`/`intersect`/`subtract`; `+=` and `-=` change the collection of a `val` in place and give a `var` a new one. On an indexed element (`lists[i] += x`) they are not supported, since a `List` and a `MutableList` have the same type here (golden `list_operators`).
- `Result`: `getOrElse`, `onSuccess`, `onFailure`, `map`, `mapCatching`, `recover`, `recoverCatching`; `x.runCatching { }` (golden `result_functions`).
- Returns out of lambdas: `return@label` (`l@ { }` or the name of the called function) and `return` leaving the enclosing function from any lambda of an inline function, not only the ones expanded in place (goldens `labeled_returns`, `lambda_return_values`, `non_local_returns`, `coroutine_lambda_returns`). Before, `any { return x }` or `runCatching { return x }` returned from the lambda only.
- `forEach` of maps, strings and ranges, the entry of a map loop as a value (`Map.Entry<K, V>`, `for (e in map) println(e)`), `Map.toList()`, `::println` / `::print` as function values, `forEach({ ... })` (golden `for_each`). A lambda capturing the key or the value of a map loop no longer hangs the compiler.
- Suspend calls in lambdas of inline functions (`runCatching { delay(1) }`, `xs.any { f(it) }`, the program's own `inline fun`): the function is compiled a second time as a suspending copy whose lambda parameters suspend (golden `suspending_lambdas`).
- Types of `if`, `when` and `?:` whose branches do not have one type by themselves: `emptyList()`, `mapOf()` and other generic calls take the type of the other branch, `Int?` next to `Int` makes an `Int?` (golden `branch_types`).
- `x as T` with a nullable type argument (`T = Int?`, `String?`): null passes through (golden `nullable_type_arguments`).
- `getOrElse`, `getOrDefault`, `recover` and `recoverCatching` of `Result` with a value of another type: `getOrElse { null }` of a `Result<Int>` is an `Int?`, two subclasses give their common superclass (golden `result_recovery`).
- `AutoCloseable`, its `use`, `addSuppressed` and `suppressedExceptions` (golden `closeable_use`).
- `kotlinx.coroutines.sync`: `Mutex` with owners, `Semaphore`, `withLock` and `withPermit`; first come, first served, and a cancelled waiter leaves the queue (golden `mutex_semaphore`).
- Local classes and anonymous objects use the members of the classes around them (`n`, `h()`, `this@C.n`, companion members, the receiver of an extension function), from methods, property initializers, `init` blocks, getters, `by lazy` and interface default methods. A closure in a property initializer reads a `var` of the constructor as the property, not its first value (golden `object_outer_members`). Refused rather than guessed: a name that may also belong to the receiver of a lambda around the object (`with(x) { object { ... } }`).
- Local classes and anonymous objects capture values whose type is not written down: lambda parameters, `it`, loop variables, `val x = f()` (golden `captures_without_types`). Not done: capturing a `var` that changes, and such captures in a class whose name is used as a type.
- Primitive arrays: `forEach`, `indexOf`/`lastIndexOf`/`contains`, `copyOf(n)`, `copyOfRange`, `sliceArray`; `count { }` of ranges, `Collection` as a type (of lists), `joinTo`, `runningReduce`, `chunked`/`windowed` with a transform, `"b" to listOf()` next to a pair with a known type; `Double.MIN_VALUE` prints `4.9E-324` as in Kotlin/Native (golden `library_gaps`).
- Overloads of methods (classes, interfaces, objects, companions; virtual, generic, operators, member extensions), of extensions with one receiver type and of generic functions; the call picks by argument count, names and types. Not yet: `::f` of an overload without an expected function type, as in `map(q::f)` (goldens `method_overloads`, `extension_overloads`).
- Constructor calls: a lambda after the arguments, for generic classes typed by the other arguments; several secondary constructors without a primary one, also a parameterless one (golden `constructor_calls`). `::f` of an overloaded function passed to a list function takes the overload for the elements.
- Enum classes and companions: `entries`, `values()`, `valueOf()` and the entries without the class name in the class, its companion and the bodies of its entries; the companion is initialized after the entries; members of the companions of superclasses. A parameter or a local variable with the name of a companion member or an enum entry hides it (before, the member was read) (golden `enum_members`).
- `when` over a `Char`, a `Boolean` (exhaustive without `else`) and nullable ones; an override with a result of a subtype; `vararg` parameters of constructors, also of generic, enum and base classes; `binarySearch`, `maxOfOrNull`/`minOfOrNull`, `toSortedMap` (golden `when_and_varargs`).
- Variables declared in a lambda hide the members of the class around it that have the same name (before, the member was read or the program was refused); a generic extension whose result nests its receiver type (`fun <T> Box<T>.boxed(): Box<Box<T>>`, which made the compiler run without end); arguments of a base class constructor get the types of its parameters, default values and names (golden `lambda_names`).
- `kotlin.random`: `Random(seed)` with the numbers of Kotlin, `Random.Default` (seeded from the clock), own subclasses that define `nextBits`, `random`/`randomOrNull`/`shuffled`/`shuffle`; a companion object as a value (`val r: Random = Random`); `isNaN`, `isInfinite`, `isFinite`, `toBits`, `toRawBits`, `fromBits`. Not yet: a subclass of `Random` that overrides an overload with parameters is refused (golden `random`).
- Text outside ASCII survives `substring`, `split`, `replace`, `filter`, `reversed`, case mapping, JSON and loops that copy it char by char (it was encoded twice); `length` and indexes still count bytes (goldens `text_non_ascii`, `serialization_non_ascii`).
- Coroutines: Flow `take`/`drop`/`onEach`/`transform`/`fold`/`count`/`first`, `Channel.receiveAsFlow`, `withTimeout`/`withTimeoutOrNull` (virtual time), `withContext`, `Dispatchers.Default/IO/Main/Unconfined` (single-threaded), `List<Job>.joinAll()`, `List<Deferred>.awaitAll()`.
- Flow: `catch`, `onStart`, `onCompletion`, `onEmpty`, `retry`, `takeWhile`, `dropWhile`, `filterNot`, `mapNotNull`, `withIndex`, `scan`/`runningFold`, `reduce`, `single`, `last`, `first { }`, `distinctUntilChanged(By)`, `buffer`, `conflate`, `flowOn`, `mapLatest`, `collectLatest`, `collectIndexed`, `launchIn`, `emitAll`, `emptyFlow`, `channelFlow`; `MutableStateFlow`/`StateFlow`; `cancelAndJoin`, `tryReceive`. `combine` makes one value of changes that arrive together. An element sent to a waiting receiver is handed to it at once, in the order the receivers came, and the sender goes on (goldens `flow_functions`, `state_flow`, `channel_handoff`).
- `SharedFlow`/`MutableSharedFlow` with replay, extra buffer and all three overflow policies, `onSubscription`, `subscriptionCount`; `shareIn` and `stateIn` with `SharingStarted.Eagerly`, `Lazily` and `WhileSubscribed`; `debounce`, `sample`, `combine(a, b)` and `combine(a, b, c)`, `cancel()` of a scope (goldens `shared_flow`, `flow_sharing`). When an `emit` that waits is cancelled, the ones queued behind it still reach every collector; kotlinx.coroutines 1.11 loses one of them without a buffer. Not yet: a `MutableStateFlow` as a `MutableSharedFlow`, a shared flow as a `FlowCollector`, timeouts as `Duration`.
- A suspend function with an expression body needs no declared return type (golden `suspend_inferred_types`).
- `print` and `println` write nothing of a template before all of it is computed (golden `template_order`).
- Serialization: `@Serializable` enums (by name), `@SerialName`, default values for missing keys, nested lists, `Json.decodeFromString<T>(s)` / `encodeToString<T>(v)`.
- Serialization: `Json { ... }` settings, calls without a serializer (also in inline functions with a reified `T`), serializers written by hand, `@Transient`, `@Required`, `@EncodeDefault`, `@JsonNames`, and the error messages of the real library except for offsets in the text (goldens `kotlinx_serialization_json`, `kotlinx_serialization_custom`).
- Serialization: properties outside the primary constructor and those of `@Serializable` superclasses (golden `kotlinx_serialization_body_properties`); abstract classes and interfaces whose subclasses a `SerializersModule` names (golden `kotlinx_serialization_open`).
- `when (val x = ...)` (golden `when_subject_variable`); a name in nested lambdas with receivers belongs to the innermost receiver that has it, and `data object` prints its name (golden `nested_receivers`).
- FFI demos: HTTP/1.0 server on sockets (`ffi/ffi_http`) and SQLite DAO (`ffi/ffi_sqlite`, `-lsqlite3` via `<test>.link`), both under --leak-check. Analysis: `docs/KTOR_ROOM.md`.

## 2. Current numbers
- `compiler/test.sh`: ALL PASSED (Mac).
- Upstream (`compiler/tests/upstream`, JetBrains/kotlin @ cd1cb3f): 4155/4155 kept tests pass; 55 candidates miscompile
  and are not kept ([report](../compiler/tests/upstream/report.md)).
  The macOS [leak baseline](../compiler/tests/upstream/leak-baseline-macos.txt) tracks outstanding failures
  from `run.py --leak-check`.
- Reference tests (`~/Grok/upref`, 119 files, rerun on this branch): 80/119 PASS, 39 UNSUPPORTED, no MISCOMPILE/crash.
  UNSUPPORTED by cause:
  - PCLA "lambda with receiver needs a known receiver type" (6): kt52838b/c (`this as Derived<*>`), kt66359a/b (typealias / two linked variables), kt67993, plus KT-60855 (skipped).
  - Other PCLA (3): kt51988 (`unknown type B1`, generic member of the receiver), memberScope (`emit(null)` -> nullable Int vs pointer), propagateInference (`Throwable?`).
  - Context parameters (6): default value / vararg in adapted references, `CharSequence`, companion object in context, functional type, kt74998, same arg for context and extension, context properties without explicit type.
  - Suspend conversion / callable references (6): `suspend` call outside coroutine (2), `::write`, `$FnS` vs `$Fn` (kt44710, unitConversionWithSuspend), `suspend` as a function name (kt51718).
  - Fun interface / SAM / unit conversion / big arity (`expected identifier`) (6), incl. localObjectReturnedFromWhen.
  - Parser: labels `@` (nonLocalReturn x2), top-level `->` (startCoroutineWithCallerContinuation).
  - Misc (7): `Char? == Char`, `Int as String` on extension receiver, `$FnR` vs `$Fn` (kt4228), function expression extension, `MutableCollection`, type parameter in local data class, vararg call from suspend.

## 3. Remaining work

Rule for every step: one change -> `compiler/test.sh` green, upstream 3093/3093, new golden test under `--leak-check` -> commit, push to a feature branch, PR. main only via PR.

### Open work, 2026-12-31
As of main `9301c37` ZKotlin is in development: no release and no tag exist. On the last `compiler` run on main
(2026-12-29) every job passed except one macOS job, which no hosted runner picked up. The priorities below cut across
the numbered lists that follow; those keep the detail.

**P1**
- [ ] **Move the zgc pin past the December memory fixes.** Compiled programs get the fixes for a double free
  (`perceus`, `incremental`), a use after free (`compact`, the default of `--target=js`) and an overflow in microsecond
  budgets. Done when the pin contains the three fixes and tests, leak check, Wasm size budget and GC benchmarks pass.
  Source: [zgc#45](https://github.com/pyrlyn/zgc/pull/45), [zgc#46](https://github.com/pyrlyn/zgc/pull/46),
  [zgc#58](https://github.com/pyrlyn/zgc/pull/58), [PROVENANCE.md](../native/gc/PROVENANCE.md).
- [ ] **Bring miscompiles and crashes in the upstream tests to zero on every target.** Done when a new run after the
  fixes below records none on native, JavaScript, JVM, WebAssembly and .NET, or each rest has its own issue. Source:
  [#350](https://github.com/pyrlyn/zkotlin/pull/350) (native 58 and 2, JavaScript 86 and 4, WebAssembly 56 and 9 on main).

**P2**
- [ ] **Star projections, casts to generic classes, on-demand return types.** Done when kt52838b/c, kt66359a/b and
  kt67993 pass. Source: items 7, 8, 9 and 22; [constraint solver plan](../compiler/docs/constraint-solver-plan.md).
- [ ] **Unsupported upstream tests.** Done when the groups that have no issue yet are filed or marked as not planned.
  Source: items 11 and 12; [#22](https://github.com/pyrlyn/zkotlin/issues/22).
- [ ] **Runtime and test-script points of the review.** Done when each point is fixed or documented as a limit. Source:
  [review notes](review/2026-12-27-review-notes.md).
- [ ] **Serialization.** `contextual`, `defaultDeserializer`, generic classes, properties with accessors, error offsets.
  Done when each has a golden test. Source: items 19 to 21.
- [ ] **Coroutines.** `delay` on a real clock, and the upstream coroutine tests. Done when both run in the test suite.
  Source: items 15 and 18.
- [ ] **TLABs in the epoch collector.** Done when the acceptance list of the issue is met. Source:
  [#6](https://github.com/pyrlyn/zkotlin/issues/6).

**P3**
- [ ] **Path to Ktor and Room.** Several modules, `expect`/`actual`, `typeOf`, non-blocking I/O, a source-generator
  hook. Done when each has a golden test. Source: [Ktor and Room](KTOR_ROOM.md).
- [ ] **Housekeeping.** Done when [STATUS.md](../STATUS.md) no longer lists finished features as missing and the unused
  `bench/zigjit/` is gone (item 32).

**In progress**
- Upstream sync, checks per target and a daily update: draft [#350](https://github.com/pyrlyn/zkotlin/pull/350).
- Fixes for wrong results and crashes, one cause per pull request: drafts
  [#345](https://github.com/pyrlyn/zkotlin/pull/345) to [#349](https://github.com/pyrlyn/zkotlin/pull/349) and
  [#351](https://github.com/pyrlyn/zkotlin/pull/351) to [#383](https://github.com/pyrlyn/zkotlin/pull/383). Their full
  checks on all targets are still to run.
- The .NET target has every step of its roadmap done and stays experimental:
  [#253](https://github.com/pyrlyn/zkotlin/issues/253).

### P0 - correctness and memory
1. Done: ArrayList, HashMap values (#177), `Array<T>` (a list); epoch through collection owners and write barriers (#180). HashMap with keys other than Int/Long/Char/String, or with nullable primitive values, is the library class `HashMap__` (`map_keys`), traced like any class.
2. Done: lambdas and coroutines capturing collections and their owners are leak-free (`leaks_lambdas_coroutines`, `kotlinx_coroutines_more`).
3. Done: replace the "neighbouring builder within a few lines" heuristic (`8a57783`, `f525d34`) with a real common type of `if`/`when` branches.
4. Done: fix codegen for nullable result `K?` (LLVM got `ret i32` for `ptr`) and turn substituteStub `K?` inference back on.
5. Done: `run.py --leak-check` now covers failed indexed stores (withGetter), non-local returns from inline list operations (kt66017) and overwritten globals (initEnumAfterObjectAccess) with no leak exemptions.
6. Done (`ff51827`, moved to section 1): constructor arguments already evaluated leak when a later argument throws; leading-dot continuation line inside a class body fails to parse; companion `val` with a custom getter makes the class unknown (#175).

### P1 - remaining reference tests (39)
7. kt67993: blocked - property types are inferred (inferFields) before method return types (inferReturnTypes), so moving the initializer into a method fails ("unknown method"); even `fun m() = build { consume("x") }; val p = m()` in a class fails. Needs on-demand return-type inference from field inference.
8. kt52838b/c: blocked - needs star projections and casts to generic classes (`generic class DerivedBuildee used as Any is not supported`) plus an unconstrained type variable defaulting to `Any?`.
9. kt66359a/b (constraintsBetweenTwoStubVariables done): blocked - `GenericType<*, OT>` (star projection in a function type) and an unconstrained `X: Any`.
10. Done: contextParameters, context parameters in builder lambdas.
11. kt51988, memberScope, propagateInference (needs `Throwable`); substituteStub done.
12. Local classes capturing locals (kt65300h/i/j), suspend conversion/overloads, unit/SAM conversion, labels, rest of UNSUPPORTED by group.
13. KT-60855 (`GenericLocalClassWithLeakingTypeParameter`) - deliberately skipped.

### P2 - coroutines
14. Flow operators done (take/drop/onEach/transform/fold/count/first, receiveAsFlow). Channel capacities, `SendChannel`/`ReceiveChannel`, iteration, `cancel` and `produce` done (`coroutine_channels`). `flatMapConcat`/`flatMapMerge`/`flatMapLatest`, `zip` and `combine` done; operators take suspend lambdas (`coroutine_flow_combining`). `select` with `onReceive`, `onSend`, `onAwait`, `onJoin` and `onTimeout` done (`coroutine_select`). `receiveCatching`, `onReceiveCatching` and `selectUnbiased` done, `trySend` returns a `ChannelResult` (`coroutine_receive_catching`).
15. Done single-threaded: `withTimeout`/`withTimeoutOrNull` (virtual time), `withContext`, `Dispatchers.*`. Left: `delay` on a real clock (time is virtual by design of the deterministic scheduler).
16. Done: cancelled child runs `finally`, frames freed under --leak-check (`kotlinx_coroutines_more`); finally-over-exception leaks fixed in codegen.
17. Done: `runBlocking`, `coroutineScope` and `supervisorScope` return their block's value (`coroutine_scope_results`); `flow {}` infers its element type from `emit`.
18. Run upstream coroutines tests like upref.

### P3 - serialization
19-21. Done: data classes, nested classes, lists (also nested), maps with Int/Long/String keys, nullable, defaults, `@SerialName` (properties, classes, enum entries), enums, reified decode/encode, sealed hierarchies with the `type` key and objects, defaults left out and unknown keys rejected as in the default `Json`; custom serializers, `Json { ... }` settings, calls without a serializer; golden `kotlinx_serialization(_more, _maps, _sealed, _defaults, _json, _custom)`. properties outside the primary constructor, also inherited ones (`_body_properties`), and open polymorphism with `SerializersModule` (`_open`). Left: `contextual`, `defaultDeserializer` and other serializers than the generated one in a module, generic `@Serializable` classes, properties with a value and their own accessors, offsets in error messages.

### P4 - language and stdlib
22. Real type inference instead of local builder-inference heuristics (accumulated debt). Done so far: `listOf`/`setOf`/`mapOf` of values of different types take the expected or the common type (golden `collections_mixed`), and so do `if`/`when` branches of different types (golden `any_mixed_branches`). Nullable primitives keep their nullability in generic types and function types (golden `nullable_generics`), and pairs and maps of which only `null` is known take the rest of their type from the other values or from where they are used (golden `null_only_types`).
23. Done: `Set` (existed), `LinkedHashMap`/ordered maps, sorting, common String functions (also with `Char` arguments: `indexOf`, `contains`, `replace`, `split`, ...), `String.format` (golden `string_format`, output as on the JVM). List functions (`joinToString`, `fold`, `groupBy`, `chunked`, `partition`, `maxBy`, ...) also work on sets, ranges, primitive arrays, strings and maps (golden `collections_functions`, `collections_receivers`; other collections are copied to a list first). Collections and generic classes work as `Any`: text, equality, hash codes, type checks (golden `any_collections`). Sequences are lazy: every operator evaluates its elements one by one and at the moment Kotlin does (goldens `lazy_sequences`, `sequences_basic`), `sequence { }` and `iterator { }` are generators on the coroutine lowering (golden `sequence_builder`), and a class can implement `Iterator`, `Iterable` or `Sequence`. A list, a set or a range can be used as an `Iterable` (golden `iterable_values`); comparing two `Iterable` values or testing their type is a compile error, because the object over the collection does not tell which one it is. A loop or an operator that leaves a generator early frees it without running the `finally` blocks of its body, as in Kotlin; one that is stepped by hand with `next()` and then dropped unfinished stays allocated. `Regex` is a backtracking engine in the library (`RegexLibrary.kt`, golden `regex`): the syntax of `java.util.regex` with groups, names, look-around, back references, lazy and possessive repetition, all options but `CANON_EQ`; classes and ignoring case know ASCII letters only.
24. Done: sealed/enum exhaustiveness; `inline`/`reified` `is T` works; `by lazy` works; delegates get a `KProperty` with the name, `by map`, `ReadOnlyProperty`/`ReadWriteProperty` and `Delegates.notNull/observable/vetoable` work (golden `delegates_property_name`).
25. Done: [`--target=js`](js-target.md) emits JavaScript for Node.js and [`--target=jvm`](jvm.md) produces an executable JAR. [`--target=wasm`](usage.md#wasm-target) uses the native LLVM backend for wasm32-wasi.

### P5 - path to Ktor/Room
26-27. Done: `docs/KTOR_ROOM.md`; `ffi/ffi_http` (socket HTTP server) and `ffi/ffi_sqlite` (SQLite DAO). Verdict: upstream Ktor/Room cannot be built yet (multi-module, expect/actual, star projections, KSP); see the doc's priority list.

### P6 - process and infrastructure
28. Done: `.github/workflows/compiler.yml` (first run happens on the PR).
29. Done: from manifest.json (3093 / 2398 / 2984 of 8475); import.py not run (rule).
30. Done: `compiler/tests/reference/fetch.py` + `list.txt` + `extra/` (verified identical to ~/Grok/upref).
31. Note: `2c0230e` does not build on its own (fixed in `e85b3d2`); squash-merged, matters only for bisecting branch history.
32. `bench/zigjit/` unused; deleting needs Ivan's yes.

### GC / Polar Quest
- Done: `epoch` is the default GC; the old default was renamed `perceus` (#161, merged 2026-11-04 17:13 Kyiv).
- Done: deferred live old-generation roots in epoch (#174, merged 2026-11-04 16:33 Kyiv).
- Done: incremental Bacon–Rajan collector (`--gc=incremental`, #7, #8, #9). It remains selectable and is the only additional pause-reduction method.
- Open: thread-local allocation buffers (TLABs) are not started. Tracked in #6; plan in [zgc `docs/next-epochs-tlab.md`](https://github.com/pyrlyn/zgc/blob/main/docs/next-epochs-tlab.md).
- Cancelled: type-based acyclic analysis, arenas/regions, hazard pointers.
- Note: the pin is `2093b2e` ([zgc#41](https://github.com/pyrlyn/zgc/pull/41)), which includes the 48-bit epoch page bitmap ([zgc#26](https://github.com/pyrlyn/zgc/pull/26)). See `native/gc/PROVENANCE.md`.
- Benchmark thresholds track the latest baseline.

## 4. Open PRs and decisions
- Polar Quest #161 (epoch default) and #174 (deferred live old-generation roots) are merged; remaining TLAB work is tracked in #6.
- Merged: #161, #174, #175 (leak-check golden, IR checks), #176 (coroutines/serialization, `afeeae3`), #177 (HashMap cycles, `20b175c`), #183 (Boehm bench-only).
- Decisions for Ivan: delete `~/Grok/kotlinx-main`; delete `bench/zigjit/`; stop the two-hourly #176 report routine.
