package zkotlin

/** Keep an unpaired UTF-16 unit as a three-byte WTF-8 sequence until its other half arrives. */
internal fun literalBytes(s: String): ByteArray {
    if (s.none { it.isSurrogate() }) return s.encodeToByteArray()
    val out = ByteArray(s.length * 3)
    var pos = 0
    var start = 0
    fun copy(end: Int) {
        val bytes = s.encodeToByteArray(start, end)
        bytes.copyInto(out, pos)
        pos += bytes.size
    }
    for (i in s.indices) {
        val c = s[i]
        if (!c.isSurrogate()) continue
        if (c.isHighSurrogate() && s.getOrNull(i + 1)?.isLowSurrogate() == true) continue
        if (c.isLowSurrogate() && s.getOrNull(i - 1)?.isHighSurrogate() == true) continue
        copy(i)
        out[pos++] = 0xed.toByte()
        out[pos++] = (0x80 or ((c.code shr 6) and 63)).toByte()
        out[pos++] = (0x80 or (c.code and 63)).toByte()
        start = i + 1
    }
    copy(s.length)
    return out.copyOf(pos)
}

/** Join adjacent surrogate halves into a new builder without mutating immutable string storage.
 * Every successful match shrinks six bytes to four. Check each byte before looking at the next
 * so a terminator in a partial match always stops the lookahead.
 */
internal const val JOIN_SURROGATES = """
define internal ptr @k.string.finishText(ptr %builder) nounwind {
entry:
  %s = call ptr @rt_sb_done(ptr %builder)
  %dest = call ptr @rt_sb_new()
  br label %loop
loop:
  %src = phi ptr [ %s, %entry ], [ %r1, %emit ], [ %r6, %pair ]
  %byte = load i8, ptr %src
  %r1 = getelementptr i8, ptr %src, i64 1
  %lead = icmp eq i8 %byte, -19
  br i1 %lead, label %check1, label %copy
check1:
  %b1 = load i8, ptr %r1
  %v1 = zext i8 %b1 to i32
  %m1 = and i32 %v1, 240
  %ok1 = icmp eq i32 %m1, 160
  %r2 = getelementptr i8, ptr %r1, i64 1
  br i1 %ok1, label %check2, label %copy
check2:
  %b2 = load i8, ptr %r2
  %v2 = zext i8 %b2 to i32
  %m2 = and i32 %v2, 192
  %ok2 = icmp eq i32 %m2, 128
  %r3 = getelementptr i8, ptr %r2, i64 1
  br i1 %ok2, label %check3, label %copy
check3:
  %b3 = load i8, ptr %r3
  %v3 = zext i8 %b3 to i32
  %m3 = and i32 %v3, 255
  %ok3 = icmp eq i32 %m3, 237
  %r4 = getelementptr i8, ptr %r3, i64 1
  br i1 %ok3, label %check4, label %copy
check4:
  %b4 = load i8, ptr %r4
  %v4 = zext i8 %b4 to i32
  %m4 = and i32 %v4, 240
  %ok4 = icmp eq i32 %m4, 176
  %r5 = getelementptr i8, ptr %r4, i64 1
  br i1 %ok4, label %check5, label %copy
check5:
  %b5 = load i8, ptr %r5
  %v5 = zext i8 %b5 to i32
  %m5 = and i32 %v5, 192
  %ok5 = icmp eq i32 %m5, 128
  %r6 = getelementptr i8, ptr %r5, i64 1
  br i1 %ok5, label %pair, label %copy
pair:
  %a = and i32 %v1, 15
  %b = and i32 %v2, 63
  %c = and i32 %v4, 15
  %hi = shl i32 %a, 16
  %mid = shl i32 %b, 10
  %lo = shl i32 %c, 6
  %upper = add i32 %hi, 65536
  %lower = or i32 %mid, %lo
  %cp = or i32 %upper, %lower
  %shift0 = lshr i32 %cp, 18
  %bits0 = and i32 %shift0, 7
  %out0 = or i32 %bits0, 240
  %raw0 = or i32 %out0, 56320
  call void @rt_sb_char(ptr %dest, i32 %raw0)
  %shift1 = lshr i32 %cp, 12
  %bits1 = and i32 %shift1, 63
  %out1 = or i32 %bits1, 128
  %raw1 = or i32 %out1, 56320
  call void @rt_sb_char(ptr %dest, i32 %raw1)
  %shift2 = lshr i32 %cp, 6
  %bits2 = and i32 %shift2, 63
  %out2 = or i32 %bits2, 128
  %raw2 = or i32 %out2, 56320
  call void @rt_sb_char(ptr %dest, i32 %raw2)
  %raw3 = or i32 %v5, 56320
  call void @rt_sb_char(ptr %dest, i32 %raw3)
  br label %loop
copy:
  %done = icmp eq i8 %byte, 0
  br i1 %done, label %exit, label %emit
emit:
  %ch = zext i8 %byte to i32
  %ascii = icmp ult i32 %ch, 128
  %raw = or i32 %ch, 56320
  %code = select i1 %ascii, i32 %ch, i32 %raw
  call void @rt_sb_char(ptr %dest, i32 %code)
  br label %loop
exit:
  call void @rt_str_release(ptr %s)
  %result = call ptr @rt_sb_done(ptr %dest)
  ret ptr %result
}

"""
