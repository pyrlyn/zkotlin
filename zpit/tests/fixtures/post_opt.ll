; The unused add is folded away by `opt` (`default<O1>`); the returned immediate remains.
define i32 @main() {
  %dead = add i32 2, 3
  ret i32 7
}
