; @inc is called but its result is discarded, so an arith-swap of the add survives.
define i32 @inc(i32 %x) {
  %r = add i32 %x, 1
  ret i32 %r
}

define i32 @main() {
  %a = call i32 @inc(i32 1)
  ret i32 0
}
