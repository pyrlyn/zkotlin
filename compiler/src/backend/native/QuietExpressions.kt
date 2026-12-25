package zkotlin

private val PRINTED_AS_IS = setOf(Ty.I8, Ty.I32, Ty.I64, Ty.U32, Ty.U64, Ty.I1, Ty.Char, Ty.F64, Ty.F32, Ty.Str)

/**
 * Whether computing and printing [e] can do nothing but that: no output, exception or suspension, also not in a
 * `toString`. Only then may `print` write a template piece by piece, which saves building the string; otherwise text
 * would be out before the template is complete. In doubt the answer is no.
 */
internal fun NativeBackend.isQuiet(e: E): Boolean = when (e) {
    is IntL, is CharL, is DblL, is BoolL -> true
    is StrL -> e.parts.all { it is StrText || isQuiet(it as E) }
    is NameE -> lookup(e.n)?.t in PRINTED_AS_IS
    is MemberE -> (e.n == "size" || e.n == "length") && !e.safe &&
        (e.recv as? NameE)?.let { lookup(it.n)?.t }.let { it is Ty.Arr || it is Ty.ListTy || it == Ty.Str }
    is UnE -> (e.op == UnOp.NEG || e.op == UnOp.PLUS || e.op == UnOp.NOT) && isQuiet(e.e)
    is BinE -> isQuiet(e.l) && isQuiet(e.r) && when (e.op) {
        BinOp.OR, BinOp.AND, BinOp.EQ, BinOp.NE, BinOp.LT, BinOp.GT, BinOp.LE, BinOp.GE, BinOp.PLUS, BinOp.MINUS, BinOp.TIMES,
        BinOp.BIT_AND, BinOp.BIT_OR, BinOp.XOR, BinOp.SHL, BinOp.SHR, BinOp.USHR -> true
        // By zero these throw.
        BinOp.DIV, BinOp.REM -> (e.r as? IntL)?.let { it.v != 0L } == true
        else -> false
    }
    else -> false
}
