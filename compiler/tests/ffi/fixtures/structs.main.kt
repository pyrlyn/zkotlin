fun main() {
    val r = alloc_rect()
    r.lo.x = 1
    r.lo.y = 2
    r.hi.x = 4
    r.hi.y = 6
    r.set_tags(0, 7)
    r.set_tags(2, 9)
    r.weight = 1.5
    r.solid = true
    println(rect_area(r.ptr))
    println("" + r.get_tags(0) + " " + r.get_tags(1) + " " + r.get_tags(2))
    println(r.weight)
    println(r.solid)
    val p = pt_make(3, 4)
    println("" + p.x + "," + p.y)
    println(pt_dot(p, r.hi))
    val g = rect_grow(r, 1)
    println(rect_area(g.ptr))
    println(rect_area(r.ptr))
    println(rect_tags_SIZE)
    try {
        r.get_tags(rect_tags_SIZE)
        println("no check")
    } catch (e: IndexOutOfBoundsException) {
        println("index checked")
    }
    p.free()
    g.free()
    r.free()
}
