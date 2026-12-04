package org.michimusic.mobile.ui.components

fun main() {
    var count = 0
    fun checkCase(actual: Boolean, expected: Boolean) {
        check(actual == expected) { "Responsive layout mismatch: actual=$actual expected=$expected" }
        count++
    }
    for (width in listOf(280f, 319f, 329f)) checkCase(signalTruthStackThreeChoices(width, 1f), true)
    for (width in listOf(330f, 360f, 393f, 480f)) checkCase(signalTruthStackThreeChoices(width, 1f), false)
    for (scale in listOf(1.3f, 1.5f, 2f, 2.5f)) checkCase(signalTruthStackThreeChoices(420f, scale), true)
    checkCase(signalTruthStackThreeChoices(420f, 1f), false)
    checkCase(signalTruthStackThreeChoices(Float.NaN, 1f), true)
    checkCase(signalTruthStackThreeChoices(420f, Float.NaN), true)
    println("KILLCRITIC_RESPONSIVE=$count/$count PASS")
}
