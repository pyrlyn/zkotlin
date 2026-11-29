; remove-store deletes the initializer in @main; remove-call deletes @add8.
; @add8 loads, adds 8, and stores (baseline exit 11). Classification skips @add8
; so only the sites in @main are counted.
define void @add8(ptr %p) {
  %v = load i32, ptr %p
  %n = add i32 %v, 8
  store i32 %n, ptr %p
  ret void
}

define i32 @main() {
  %x = alloca i32
  store i32 3, ptr %x
  call void @add8(ptr %x)
  %v = load i32, ptr %x
  ret i32 %v
}
