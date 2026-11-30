; Negate: flipping the sign of %x in `add i32 %x, 1` changes the exit code (4 -> -2).
define i32 @inc(i32 %x) {
  %r = add i32 %x, 1
  ret i32 %r
}

define i32 @main() {
  %a = call i32 @inc(i32 3)
  ret i32 %a
}
