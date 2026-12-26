# Upstream Kotlin tests on ZKotlin compiler

Upstream: https://github.com/JetBrains/kotlin @ `cd1cb3ff26c4d9a9a7d0f9fdab22e248ed0e56ba`  
Sources: compiler/testData/codegen/box, compiler/testData/codegen/boxInline, native/native.tests/testData, kotlin-native/backend.native/tests

## Counts

| status | tests |
|---|---|
| PASS | 3863 |
| N/A | 3039 |
| UNSUPPORTED | 1627 |
| MISCOMPILE | 50 |
| COMPILER_CRASH | 2 |

Kept in tree (re-runnable with `run.py`): 3863

## Unsupported features (roadmap, by test count)

| feature | tests |
|---|---|
| interfaces | 136 |
| strings / templates | 116 |
| generics | 105 |
| type inference / mismatch | 84 |
| lambdas / function types / references | 61 |
| operator/infix functions | 57 |
| objects / companion objects | 53 |
| class bodies / constructors | 49 |
| inheritance (open/abstract/sealed) | 45 |
| other: unknown type * | 27 |
| other syntax (at ':') | 24 |
| nullable types | 19 |
| property accessors / delegation | 18 |
| inline/value classes | 18 |
| other syntax (at '<eof>') | 16 |
| other: local classes that capture local variables are not supported | 14 |
| unknown context (stdlib API / unsupported decl) | 14 |
| default arguments | 13 |
| other syntax (at 'var') | 13 |
| other syntax (at '=') | 12 |
| other: unexpected character '|' | 12 |
| enum classes | 11 |
| stdlib: kotlin.test asserts | 11 |
| exceptions | 11 |
| other: override of 'foo' in C changes its signature | 10 |
| modifiers (private/const/lateinit/...) | 10 |
| other syntax (at '.') | 10 |
| other syntax (at 'inner') | 10 |
| unknown ok (stdlib API / unsupported decl) | 10 |
| local / extension functions | 9 |
| unknown contract (stdlib API / unsupported decl) | 9 |
| annotations | 8 |
| other: Unit cannot be used as Any | 7 |
| other: override of 'foo' in B changes its signature | 7 |
| other: unknown type T | 7 |
| loops / labels | 7 |
| unknown x (stdlib API / unsupported decl) | 7 |
| other: references with more than 22 parameters are not supported | 6 |
| other: unexpected character '&' | 6 |
| other: cannot build a range of Double and Double | 6 |

## N/A reasons

| reason | tests |
|---|---|
| multi-file/module test | 1922 |
| WITH_COROUTINES | 588 |
| platform/reflect import | 189 |
| IGNORE_BACKEND NATIVE/ANY | 115 |
| WITH_REFLECT | 100 |
| native test-runner directive | 71 |
| no oracle (no box() and no .out) | 28 |
| DISABLE_NATIVE | 18 |
| IGNORE_NATIVE | 8 |

Scope: Native target only. Excluded by path (not copied, not counted): JVM-only 296, JS-only 82, Wasm-only 132 tests.

Targets: only `--target=native` exists. Any remaining test whose `TARGET_BACKEND` excludes NATIVE is reported as SKIPPED_TARGET (the exclude lists should keep this at 0).

All kept tests are byte-for-byte copies of upstream; no test is adapted or patched.

Mechanism: per-backend path lists in our harness: `exclude-jvm.txt`, `exclude-js.txt`, `exclude-wasm.txt` (directories ending in `/` or single files, relative to the upstream repo; a future backend of that kind would not apply its own list). Test files are never edited. Tests that ZKotlin compiler's harness cannot run as-is (directives such as `IGNORE_BACKEND: NATIVE`, multi-file/module, reflection, coroutines) are still counted, as N/A, by `run.py`.


## Bugs (MISCOMPILE / COMPILER_CRASH)

Minimal repros in `bugs/`:

- `bugs/char_postinc_in_template.kt` — BUG: postfix increment on a Char inside a string template yields the wrong value/type.
- `bugs/ulong_compare.kt` — BUG: unsigned comparison of ULong compiled as signed.
- `bugs/ulong_literal_lexer_crash.kt` — BUG: zkotlinc crashes in Lexer.lex with kotlin.NumberFormatException on a ULong literal > Long.MAX_VALUE.
- `bugs/when_null_branch_on_int.kt` — BUG: `null` branch in `when` over a non-null Int produces invalid LLVM IR
- `bugs/when_string_nullable_null_segfault.kt` — BUG: `when` over a String? subject compares string constants against null without a null check -> SIGSEGV.

Affected upstream tests:

- MISCOMPILE `box/box/arithmetic/basic_doubleBasic.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.IllegalStateException: Expected <NaN>, actual <NaN>.\n'
- MISCOMPILE `box/box/basics/unchecked_cast1.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.IllegalStateException: ClassCastException: class Any canno
- MISCOMPILE `box/box/boxing/kt84727.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.IllegalStateException: NullPointerException\n'
- MISCOMPILE `box/box/boxing/kt84727_if.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.IllegalStateException: NullPointerException\n'
- MISCOMPILE `box/box/boxing/kt84727_inline.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.IllegalStateException: NullPointerException\n'
- MISCOMPILE `box/box/callableReference/equality/overloadedFunctionEquality.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.AssertionError: Any and Any should be equal\n'
- MISCOMPILE `box/box/casts/asWithGeneric.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.NullPointerException\n'
- MISCOMPILE `box/box/casts/kt48927_privateMethodOnDerivedCastToBase.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.IllegalStateException: ClassCastException: class ArrayList
- MISCOMPILE `box/box/casts/nativeCCEMessage/castAnonymousClass.kt` — exit=0 stdout='fail 2: class $anon0 cannot be cast to class MyObject\n' stderr=''
- MISCOMPILE `box/box/casts/nativeCCEMessage/castGlobalClass.kt` — exit=0 stdout='fail 2: class MyObject cannot be cast to class String\n' stderr=''
- MISCOMPILE `box/box/casts/nativeCCEMessage/castLocalClass.kt` — exit=0 stdout='fail 2: class MyLocalObject cannot be cast to class MyObject\n' stderr=''
- MISCOMPILE `box/box/casts/nativeCCEMessage/castToLocalClass.kt` — exit=0 stdout='fail 2: class MyObject cannot be cast to class MyLocalObject\n' stderr=''
- MISCOMPILE `box/box/closures/capturedVarsOptimization/valueClassLocalReferenceSharedBox.kt` — exit=-11 stdout='' stderr=''
- MISCOMPILE `box/box/companionBlocksAndExtensions/emptyObjectWithSupertypeWithCompanionBlock.kt` — exit=0 stdout='FAIL 2: \n' stderr=''
- MISCOMPILE `box/box/companionBlocksAndExtensions/initializersExtensions.kt` — exit=0 stdout='FAIL: initialized=true\n' stderr=''
- MISCOMPILE `box/box/controlStructures/forInCharSequenceWithIndex/forInCharSeqWithIndexStops.kt` — exit=0 stdout="fail: '0:a;1:b;2:c;3:d;'\n" stderr=''
- MISCOMPILE `box/box/controlStructures/kt513.kt` — exit=0 stdout='[1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10]\nOK\n' stde
- MISCOMPILE `box/box/evaluate/nanBitPattern.kt` — exit=0 stdout='Fail floatNegativeDivisionNaN -4194304 != 2143289344\n' stderr=''
- MISCOMPILE `box/box/extensionFunctions/kt606.kt` — exit=0 stdout='OKFAIL\n' stderr=''
- COMPILER_CRASH `box/box/functions/invoke/implicitInvokeWithFunctionLiteralArgument.kt` — /usr/lib/llvm-21/bin/opt: /home/runner/work/zkotlin/zkotlin/compiler/build/upstream-tmp/nkupzhz0sq34/t.ll:220:143: error
- COMPILER_CRASH `box/box/functions/localFunctions/nameClashAcrossDifferentContainers.kt` — /usr/lib/llvm-21/bin/opt: /home/runner/work/zkotlin/zkotlin/compiler/build/upstream-tmp/nkup31ihc5gb/t.ll:461:22: error:
- MISCOMPILE `box/box/ieee754/kt90351InlineGenericEquality.kt` — exit=0 stdout='Fail: inline nullable Double\n' stderr=''
- MISCOMPILE `box/box/inference/noCoercionToUnitWithEqualityConstraintForNullableReturnType.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.Exception: fail, result is not null: kotlin.Unit\n'
- MISCOMPILE `box/box/initializers/initializers7.kt` — exit=-11 stdout='' stderr=''
- MISCOMPILE `box/box/inlineClasses/boxReturnValueOnOverride/overrideGenericWithNullableInlineClassUpperBoundWithNonNullNullableAnyNG.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.AssertionError: x1: X(x=null)\n'
- MISCOMPILE `box/box/inlineClasses/boxReturnValueOnOverride/overrideGenericWithNullableInlineClassUpperBoundWithNonNullNullableAnyNG2.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.AssertionError: x1: X(x=null)\n'
- MISCOMPILE `box/box/inlineClasses/boxReturnValueOnOverride/overrideNullableInlineClassWithNonNullNullableAnyNullGeneric.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.AssertionError: x1: X(x=null)\n'
- MISCOMPILE `box/box/inlineClasses/boxReturnValueOnOverride/overrideNullableInlineClassWithNonNullNullableAnyNullGeneric2.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.AssertionError: x1: X(x=null)\n'
- MISCOMPILE `box/box/inlineClasses/equalityChecksInlineClassNonNullGeneric.kt` — exit=0 stdout='Fail 11\n' stderr=''
- MISCOMPILE `box/box/inlineClasses/equalityChecksNegatedInlineClassNonNullGeneric.kt` — exit=0 stdout='Fail 11\n' stderr=''
- MISCOMPILE `box/box/inlineClasses/equalityChecksNegatedNonNullGeneric.kt` — exit=0 stdout='Fail 11\n' stderr=''
- MISCOMPILE `box/box/inlineClasses/equalityChecksNegatedNullableGeneric.kt` — exit=0 stdout='Fail 11\n' stderr=''
- MISCOMPILE `box/box/inlineClasses/equalityChecksNegatedNullableGeneric2.kt` — exit=0 stdout='Fail 11\n' stderr=''
- MISCOMPILE `box/box/inlineClasses/equalityChecksNegatedPrimitiveGeneric.kt` — exit=0 stdout='Fail 11\n' stderr=''
- MISCOMPILE `box/box/inlineClasses/equalityChecksNonNullGeneric.kt` — exit=0 stdout='Fail 11\n' stderr=''
- MISCOMPILE `box/box/inlineClasses/equalityChecksNullableGeneric.kt` — exit=0 stdout='Fail 11\n' stderr=''
- MISCOMPILE `box/box/inlineClasses/equalityChecksNullableGeneric2.kt` — exit=0 stdout='Fail 11\n' stderr=''
- MISCOMPILE `box/box/inlineClasses/equalityChecksPrimitiveGeneric.kt` — exit=0 stdout='Fail 11\n' stderr=''
- MISCOMPILE `box/box/inlineClasses/kt71649.kt` — exit=-11 stdout='' stderr=''
- MISCOMPILE `box/box/objects/companionObjectAccess/companionObjectInitOrderWithSuperclass.kt` — exit=0 stdout="fail test1: 'A1.Companion\n'\n" stderr=''
- MISCOMPILE `box/box/objects/companionObjectAccess/companionObjectInitOrderWithSuperinterface.kt` — exit=0 stdout="fail test1: 'A1.Companion\n'\n" stderr=''
- MISCOMPILE `box/box/objects/companionObjectAccess/nativeCompanionInitOrderLegacy.kt` — exit=0 stdout="fail test2: 'B2.Companion\nB2.init#1\nB2.init#2\nA2.Companion\nA2.init#1\nA2.init#2\n'\n" stderr=''
- MISCOMPILE `box/box/properties/const/kt52970.kt` — exit=-11 stdout='' stderr=''
- MISCOMPILE `box/box/ranges/forInCharSequenceLengthDecreasedInLoopBody.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.IllegalStateException: Expected <1>, actual <1234>.\n'
- MISCOMPILE `box/box/ranges/forInCharSequenceLengthIncreasedInLoopBody.kt` — exit=1 stdout='' stderr='Exception in thread "main" java.lang.IllegalStateException: Expected <1234xxxx>, actual <1234xx
- MISCOMPILE `box/box/strings/kt13213a.kt` — exit=0 stdout='Failed: 71979 != 39971\n' stderr=''
- MISCOMPILE `box/box/strings/surrogatePair.kt` — exit=0 stdout='fail: ��\n' stderr=''
- MISCOMPILE `box/box/suspendConversion/suspendConversionNullableArgumentStaysNull.kt` — exit=0 stdout='fail: null argument arrived non-null\n' stderr=''
- MISCOMPILE `box/box/unit/closureReturnsNullableUnit.kt` — exit=0 stdout='Fail 1\n' stderr=''
- MISCOMPILE `box/box/unit/nullableUnit.kt` — exit=0 stdout='Fail 1\n' stderr=''
- MISCOMPILE `box/box/vararg/kt10926.kt` — exit=0 stdout='NOK\n' stderr=''
- MISCOMPILE `native/native.tests/codegen/signExtension/negativeByteAndShort.kt` — exit=0 stdout='-1\nOK\n' stderr=''
