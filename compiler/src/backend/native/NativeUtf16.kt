package zkotlin

/**
 * Decode a Kotlin Char without changing the runtime's UTF-8 storage. A cursor holds the byte
 * offset times two. An odd cursor selects the low surrogate of the same four-byte sequence.
 * The low 16 bits of a step are the Char, the remaining bits are the next cursor.
 * Check every continuation byte before advancing so truncated input never reads beyond NUL.
 */
internal const val UTF16_READ = """
define internal i64 @k.string.utfStep(ptr %s, i64 %cursor) nounwind {
entry:
  %offset = lshr i64 %cursor, 1
  %ptr = getelementptr i8, ptr %s, i64 %offset
  %raw = load i8, ptr %ptr
  %lead = zext i8 %raw to i64
  %ascii = icmp ult i64 %lead, 128
  br i1 %ascii, label %single, label %width
width:
  %valid = icmp ult i64 %lead, 245
  %start = icmp uge i64 %lead, 194
  %ok = and i1 %valid, %start
  %four = icmp uge i64 %lead, 240
  %three = icmp uge i64 %lead, 224
  %small = select i1 %three, i64 3, i64 2
  %size = select i1 %four, i64 4, i64 %small
  %mask = lshr i64 127, %size
  %base = and i64 %lead, %mask
  br i1 %ok, label %more, label %single
more:
  %i = phi i64 [ 1, %width ], [ %j, %part ]
  %acc = phi i64 [ %base, %width ], [ %cp, %part ]
  %p = getelementptr i8, ptr %ptr, i64 %i
  %v = load i8, ptr %p
  %byte = zext i8 %v to i64
  %bits = and i64 %byte, 192
  %cont = icmp eq i64 %bits, 128
  br i1 %cont, label %part, label %single
part:
  %chunk = and i64 %byte, 63
  %high = shl i64 %acc, 6
  %cp = or i64 %high, %chunk
  %j = add i64 %i, 1
  %end = icmp eq i64 %j, %size
  br i1 %end, label %decoded, label %more
decoded:
  %amount = shl i64 %size, 1
  %past = add i64 %cursor, %amount
  br i1 %four, label %pair, label %pack
pair:
  %plane = sub i64 %cp, 65536
  %upper = lshr i64 %plane, 10
  %lower = and i64 %cp, 1023
  %hi = add i64 %upper, 55296
  %lo = add i64 %lower, 56320
  %odd = and i64 %cursor, 1
  %second = icmp ne i64 %odd, 0
  %unit = select i1 %second, i64 %lo, i64 %hi
  %advance = select i1 %second, i64 7, i64 1
  %next = add i64 %cursor, %advance
  br label %pack
single:
  %one = add i64 %cursor, 2
  br label %pack
pack:
  %after = phi i64 [ %one, %single ], [ %next, %pair ], [ %past, %decoded ]
  %code = phi i64 [ %lead, %single ], [ %unit, %pair ], [ %cp, %decoded ]
  %top = shl i64 %after, 16
  %result = or i64 %top, %code
  ret i64 %result
}

define internal i64 @k.string.utfRead(ptr %s, i64 %index) nounwind {
entry:
  br label %scan
scan:
  %cursor = phi i64 [ 0, %entry ], [ %next, %read ]
  %i = phi i64 [ 0, %entry ], [ %j, %read ]
  %offset = lshr i64 %cursor, 1
  %p = getelementptr i8, ptr %s, i64 %offset
  %b = load i8, ptr %p
  %done = icmp eq i8 %b, 0
  br i1 %done, label %missing, label %read
read:
  %step = call i64 @k.string.utfStep(ptr %s, i64 %cursor)
  %next = lshr i64 %step, 16
  %j = add i64 %i, 1
  %found = icmp eq i64 %i, %index
  br i1 %found, label %hit, label %scan
hit:
  %unit = and i64 %step, 65535
  ret i64 %unit
missing:
  %complement = xor i64 %i, -1
  ret i64 %complement
}

"""
