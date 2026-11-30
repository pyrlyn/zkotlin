; Same @inc as suite_unused.ll, but the result is the exit code, so arith-swap is caught.
define i32 @inc(i32 %x) {
  %r = add i32 %x, 1
  ret i32 %r
}

define i32 @main() {
  %a = call i32 @inc(i32 1)
  ret i32 %a
}
