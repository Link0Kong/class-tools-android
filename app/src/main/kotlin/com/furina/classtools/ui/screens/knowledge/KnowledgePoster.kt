package com.furina.classtools.ui.screens.knowledge

import android.graphics.Bitmap
import android.graphics.Canvas
import com.caverock.androidsvg.SVG
import java.io.ByteArrayOutputStream
import kotlin.math.ceil

internal fun knowledgePoster(svg: String): ByteArray {
    val drawing = SVG.getFromString(svg)
    val width = ceil(drawing.documentWidth).toInt()
    val height = ceil(drawing.documentHeight).toInt()
    require(width in 1..900 && height in 1..16000) { "长图尺寸超过限制" }
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    return try {
        drawing.renderToCanvas(Canvas(bitmap))
        ByteArrayOutputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            output.toByteArray()
        }
    } finally {
        bitmap.recycle()
    }
}
