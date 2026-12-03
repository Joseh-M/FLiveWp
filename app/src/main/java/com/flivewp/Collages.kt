package com.flivewp

/** 30 preset collage layouts (x, y, w, h, rotation) in 0..1 screen units, plus a freeform one. */
object Collages {
    val names = ArrayList<String>()
    val cells = ArrayList<List<FloatArray>>()
    const val FREE = 31
    private fun r(vararg d: Double) = FloatArray(5) { d.getOrElse(it) { 0.0 }.toFloat() }
    private fun grid(rows: Int, cols: Int) = List(rows * cols) { r((it % cols).toDouble() / cols, (it / cols).toDouble() / rows, 1.0 / cols, 1.0 / rows) }
    private fun add(n: String, l: List<FloatArray>) { names += n; cells += l }
    val DEF = listOf(r(.05, .1, .5, .4), r(.4, .3, .5, .4), r(.15, .55, .5, .4))
    fun free(s: String): List<FloatArray> = s.split(";").mapNotNull { l -> l.split(",").mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 5 }?.toFloatArray() }
    fun cellsFor(s: String): List<FloatArray> = free(s).ifEmpty { DEF }
    fun ser(l: List<FloatArray>) = l.joinToString(";") { it.joinToString(",") }

    init {
        for ((rw, cl) in listOf(1 to 2, 2 to 1, 2 to 2, 1 to 3, 3 to 1, 2 to 3, 3 to 2, 3 to 3, 4 to 2, 2 to 4, 4 to 4)) add("Grid ${cl}×$rw", grid(rw, cl))
        add("Hero left", listOf(r(0.0, 0.0, .66, 1.0), r(.66, 0.0, .34, .5), r(.66, .5, .34, .5)))
        add("Hero right", listOf(r(.34, 0.0, .66, 1.0), r(0.0, 0.0, .34, .5), r(0.0, .5, .34, .5)))
        add("Hero top", listOf(r(0.0, 0.0, 1.0, .66), r(0.0, .66, .5, .34), r(.5, .66, .5, .34)))
        add("Hero bottom", listOf(r(0.0, .34, 1.0, .66), r(0.0, 0.0, .5, .34), r(.5, 0.0, .5, .34)))
        add("Hero left+3", listOf(r(0.0, 0.0, .6, 1.0), r(.6, 0.0, .4, .333), r(.6, .333, .4, .334), r(.6, .667, .4, .333)))
        add("Hero top+3", listOf(r(0.0, 0.0, 1.0, .6), r(0.0, .6, .333, .4), r(.333, .6, .334, .4), r(.667, .6, .333, .4)))
        add("Frame", listOf(r(0.0, 0.0, 1.0, .2), r(0.0, .8, 1.0, .2), r(0.0, .2, .2, .6), r(.8, .2, .2, .6), r(.2, .2, .6, .6)))
        add("Pinwheel", listOf(r(0.0, 0.0, .6, .4), r(.6, 0.0, .4, .6), r(.4, .6, .6, .4), r(0.0, .4, .4, .6)))
        add("Mosaic", listOf(r(0.0, 0.0, .5, .6), r(.5, 0.0, .5, .3), r(.5, .3, .25, .3), r(.75, .3, .25, .3), r(0.0, .6, 1.0, .4)))
        add("Brick", listOf(r(0.0, 0.0, .5, .33), r(.5, 0.0, .5, .33), r(0.0, .33, .33, .34), r(.33, .33, .34, .34), r(.67, .33, .33, .34), r(0.0, .67, .5, .33), r(.5, .67, .5, .33)))
        add("Steps", listOf(r(0.0, 0.0, 1.0, .25), r(0.0, .25, .75, .25), r(0.0, .5, .5, .25), r(0.0, .75, .25, .25)))
        add("Columns", listOf(r(0.0, 0.0, .2, 1.0), r(.2, 0.0, .5, 1.0), r(.7, 0.0, .3, 1.0)))
        add("Rows", listOf(r(0.0, 0.0, 1.0, .2), r(0.0, .2, 1.0, .5), r(0.0, .7, 1.0, .3)))
        add("Golden", listOf(r(0.0, 0.0, .618, 1.0), r(.618, 0.0, .382, .618), r(.618, .618, .382, .382)))
        add("Scatter 3", listOf(r(.05, .1, .5, .35, -8.0), r(.42, .32, .5, .35, 6.0), r(.12, .58, .5, .35, -3.0)))
        add("Scatter 5", listOf(r(.03, .04, .45, .3, -6.0), r(.5, .1, .45, .3, 5.0), r(.1, .38, .45, .3, 4.0), r(.52, .45, .42, .3, -5.0), r(.25, .72, .5, .25, -2.0)))
        add("Stack", listOf(r(.1, .1, .6, .45, -6.0), r(.25, .3, .6, .45, 4.0), r(.15, .55, .6, .4, -2.0)))
        add("Hero+strip", listOf(r(0.0, 0.0, 1.0, .7), r(0.0, .7, .25, .3), r(.25, .7, .25, .3), r(.5, .7, .25, .3), r(.75, .7, .25, .3)))
        add("Picture-in-picture", listOf(r(0.0, 0.0, 1.0, 1.0), r(.55, .6, .4, .3)))
    }
}
