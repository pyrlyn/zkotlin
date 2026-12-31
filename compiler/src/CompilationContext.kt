package zkotlin

/**
 * Mutable frontend/codegen data owned by one compilation, not by the process. The small compatibility objects
 * (LamIds, RefLambdas, etc.) are views of this context so parser helpers and backend restarts share it, but a later
 * compileToIr starts with empty caches/counters and cannot retain ASTs or names from an earlier compilation.
 * The compiler pipeline is single-threaded; concurrent callers must serialize compileToIr calls.
 */
class CompilationContext {
    var companionBlocks = true
    var surrogateEscapes = false
    val constFields = HashSet<String>()
    val refTypeArgs = HashMap<NameE, List<TypeRef>>()
    val externs = HashSet<String>()
    val ifaceSuperArgs = HashMap<String, Map<String, List<TypeRef>>>()
    val overloads = HashMap<String, List<FunD>>()
    /** Source names of the methods that have overloads (renameMethodOverloads). */
    val methodOverloads = HashSet<String>()
    /** By reference and parameter types, which differ between the instances of a generic function. */
    val overloadReferences = HashMap<Pair<String, String>, LambdaE>()
    val refLambdas = HashMap<Pair<UnE, String>, LambdaE>()
    val refSetters = HashMap<Pair<UnE, String>, LambdaE>()
    /** Body of a lambda with a set or an array as its value -> the body that makes a list of it. */
    val listBodies = HashMap<Block, Block>()
    val recvCaps = HashMap<Block, Block>()
    val thisCaps = HashMap<Block, Block>()
    val suspConvLambdas = HashMap<String, LambdaE>()
    val recvLambdas = HashMap<Block, Block>()
    /** Body of a receiver lambda and the class of its receiver -> the body that finds the members of that class in it. */
    val ownReceiverNames = HashMap<Pair<Block, String>, Block>()
    val typeParamBounds = HashMap<String, TypeRef>()
    val reifiedTypeParams = HashSet<String>()
    val unboundedTypeParams = HashSet<String>()
    val recvLocalClasses = HashMap<String, String>()
    val implicitLocalClasses = HashSet<String>()
    val recvCapTypes = HashMap<String, TypeRef>()
    /** Kotlin/Native names for cast diagnostics, independent of lifted symbols. */
    val localClassNames = HashMap<String, String>()
    val liftedLocals = HashSet<String>()
    val nestedClasses = HashMap<String, String>()
    /** Names that [uniqueNestedNames] gave to nested classes -> the names that the program wrote. */
    val uniqueNested = HashMap<String, String>()
    val ctxRecvFnTypes = ArrayList<Pair<List<TypeRef>, Int>>()
    val recvCallNames = HashMap<CallE, NameE>()
    /** The lambda of each `filterIsInstance<R>()` call: one per call, as a lambda class is found by its block. */
    val instanceFilters = HashMap<CallE, Block>()
    var nextLambda = 0
    var nextArg = 0
    var usesRef = false
    /** Classes declared by the prelude (not by the program): `--memory=arc` reports their possible cycles apart. */
    val libClasses = HashSet<String>()
    /** Top-level functions declared by the prelude or `Any` support, not by the program. */
    val libFuns = HashSet<String>()
    /** The program needs `Any` though its text does not show it ([NeedAny]). */
    var forceAny = false
    /** Variables used by a closure of a call named like an inlined one (`forEach`, `map`), found by earlier tries ([NeedBoxes]). */
    val closureVars = HashSet<String>()
    /** Variables left unboxed only because the lambda using them is expected to be inlined (boxCapturedVars). */
    val unboxedVars = HashSet<String>()
    /** The [unboxedVars] that a closure captured by value. */
    val missingBoxes = HashSet<String>()
    /** Last [RetS.id] given out. */
    var nextReturn = 0
    /** A `return` leaves a lambda compiled to a class, so the program needs [KX_NON_LOCAL] ([NeedNonLocal]). */
    var forceNonLocal = false
    /** Returns (by [RetS.id] and the depth of the call) that leave a lambda compiled to a class, found by earlier passes. */
    val nonLocalReturns = HashSet<Pair<Int, Int>>()
    /** Calls rewritten for such a return, by lambda and return type: later passes must meet the same lambda blocks. */
    val nonLocalCalls = HashMap<Pair<Block, Ty>, E>()
    /** Calls of `Result` functions lowered to blocks, see [resultCall]. */
    val resultCalls = HashMap<CallE, Block>()
    val subListCalls = HashMap<CallE, CallE>()
    /** Lambdas compiled to classes, by class name. */
    val lambdaBlocks = HashMap<String, Block>()
    /** Lambdas passed to plain (inline) functions that call suspend functions, found by earlier passes (SuspendingLambdas.kt). */
    val suspendingLambdas = HashSet<Block>()
    /** Suspending copies of functions, by the function and the indices of its suspending parameters. */
    val suspendingCopies = HashMap<Pair<FunD, List<Int>>, FunD>()
    /** Bodies of `for` loops over maps with the entry replaced by a key and a value variable (see mapFor). */
    internal val mapLoops = HashMap<Block, MapLoop>()
    /** Basename used in `!DIFile` (and therefore zpit's `loc = "line L"` mapping). */
    var sourceFile: String = DEBUG_DEFAULT_FILE
    /** Directory component of `!DIFile`. */
    var sourceDir: String = DEBUG_DEFAULT_DIR
    /** When true, NativeBackend emits line-tables-only `!DILocation` (CLI `--emit-llvm` / `-S`, and the dotnet PDB). */
    var emitDebugInfo: Boolean = false
    /**
     * Dotnet standard-exception records ([ClrExc]) instead of native vtable objects.
     * Default false, so [compileToIr] keeps the native ABI unless the caller opts in.
     */
    var clrExceptions: Boolean = false
    /**
     * Dotnet class records ([ClrObj]) instead of native vtable objects.
     * Default false, so [compileToIr] keeps native vtables unless the caller opts in.
     */
    var clrObjects: Boolean = false
}

internal var compilationContext = CompilationContext()
