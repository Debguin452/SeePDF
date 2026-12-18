import io.github.debguin452.seepdf.PagerMath
import io.github.debguin452.seepdf.Versions

fun check(name: String, ok: Boolean) {
    if (!ok) throw AssertionError(name)
}

fun main() {
    check("limits whole", PagerMath.limits(3f, 9) == (2f to 4f))
    check("limits mid", PagerMath.limits(3.4f, 9) == (3f to 4f))
    check("limits first", PagerMath.limits(0f, 9) == (0f to 1f))
    check("limits last", PagerMath.limits(9f, 9) == (8f to 9f))
    check("forward past third", PagerMath.release(3.4f, 3f, 0f, false, 9) == 4)
    check("forward short", PagerMath.release(3.2f, 3f, 0f, false, 9) == 3)
    check("flick back cancels", PagerMath.release(3.4f, 3f, -1.2f, false, 9) == 3)
    check("flick on completes", PagerMath.release(3.2f, 3f, 1.2f, false, 9) == 4)
    check("caught mid flight flick back", PagerMath.release(3.6f, 3.6f, -1.2f, false, 9) == 3)
    check("cancelled", PagerMath.release(2.8f, 3f, 0f, true, 9) == 3)
    check("first page back", PagerMath.release(0f, 0f, -2f, false, 9) == 0)
    check("last page forward", PagerMath.release(9f, 9f, 2f, false, 9) == 9)
    check("one page file", PagerMath.release(0f, 0f, 2f, false, 0) == 0)
    check("step mid forward", PagerMath.step(3.4f, 1, 9) == 4)
    check("step mid back", PagerMath.step(3.4f, -1, 9) == 3)
    check("step whole forward", PagerMath.step(3f, 1, 9) == 4)
    check("step whole back", PagerMath.step(3f, -1, 9) == 2)
    check("step first", PagerMath.step(0f, -1, 9) == 0)
    check("step last", PagerMath.step(9f, 1, 9) == 9)
    check("settle short", PagerMath.settleMs(0f) == 320L)
    check("settle full", PagerMath.settleMs(1f) == 460L)
    check("newer", Versions.isNewer("1.3.1", "1.3.0"))
    check("newer minor", Versions.isNewer("v1.4.0", "1.3.9"))
    check("same", !Versions.isNewer("1.3.0", "1.3.0"))
    check("older", !Versions.isNewer("1.2.9", "1.3.0"))
    check("dev build", !Versions.isNewer("1.3.0", "dev"))
    println("ok")
}
