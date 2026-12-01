package br.com.cryp.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Conjunto exclusivo de icones vetoriais geometricos de traco fino uniforme (1.5dp).
 * Peso < 4 KB (evita puxar `material-icons-extended` de +15 MB no projeto).
 */
object CrypIcons {
    private val stroke = SolidColor(Color.White)

    val Lock: ImageVector by lazy {
        icon("Lock") {
            // Corpo retangular do cadeado
            path(stroke = stroke, strokeLineWidth = 1.7f, strokeLineJoin = StrokeJoin.Miter) {
                moveTo(5f, 11f); lineTo(19f, 11f); lineTo(19f, 21f); lineTo(5f, 21f); close()
            }
            // Arco superior
            path(stroke = stroke, strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Square) {
                moveTo(8f, 11f); lineTo(8f, 7f)
                curveTo(8f, 4.8f, 9.8f, 3f, 12f, 3f)
                curveTo(14.2f, 3f, 16f, 4.8f, 16f, 7f)
                lineTo(16f, 11f)
            }
            // Fenda vertical
            path(stroke = stroke, strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Square) {
                moveTo(12f, 14.5f); lineTo(12f, 17.5f)
            }
        }
    }

    val Key: ImageVector by lazy {
        icon("Key") {
            path(stroke = stroke, strokeLineWidth = 1.7f, strokeLineJoin = StrokeJoin.Miter) {
                moveTo(8f, 7f); lineTo(12f, 7f); lineTo(12f, 13f); lineTo(8f, 13f); close()
                moveTo(12f, 10f); lineTo(21f, 10f)
                moveTo(18f, 10f); lineTo(18f, 13.5f)
                moveTo(21f, 10f); lineTo(21f, 13f)
            }
        }
    }

    val Settings: ImageVector by lazy {
        icon("Settings") {
            path(stroke = stroke, strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Square) {
                moveTo(4f, 6f); lineTo(20f, 6f)
                moveTo(4f, 12f); lineTo(20f, 12f)
                moveTo(4f, 18f); lineTo(20f, 18f)
            }
            path(fill = stroke) {
                moveTo(8f, 4f); lineTo(11f, 4f); lineTo(11f, 8f); lineTo(8f, 8f); close()
                moveTo(14f, 10f); lineTo(17f, 10f); lineTo(17f, 14f); lineTo(14f, 14f); close()
                moveTo(7f, 16f); lineTo(10f, 16f); lineTo(10f, 20f); lineTo(7f, 20f); close()
            }
        }
    }

    val Search: ImageVector by lazy {
        icon("Search") {
            path(stroke = stroke, strokeLineWidth = 1.7f) {
                moveTo(11f, 4f)
                curveTo(14.87f, 4f, 18f, 7.13f, 18f, 11f)
                curveTo(18f, 14.87f, 14.87f, 18f, 11f, 18f)
                curveTo(7.13f, 18f, 4f, 14.87f, 4f, 11f)
                curveTo(4f, 7.13f, 7.13f, 4f, 11f, 4f)
                close()
            }
            path(stroke = stroke, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Square) {
                moveTo(16.2f, 16.2f); lineTo(20.5f, 20.5f)
            }
        }
    }

    val Close: ImageVector by lazy {
        icon("Close") {
            path(stroke = stroke, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Square) {
                moveTo(6f, 6f); lineTo(18f, 18f)
                moveTo(18f, 6f); lineTo(6f, 18f)
            }
        }
    }

    val Plus: ImageVector by lazy {
        icon("Plus") {
            path(stroke = stroke, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Square) {
                moveTo(12f, 5f); lineTo(12f, 19f)
                moveTo(5f, 12f); lineTo(19f, 12f)
            }
        }
    }

    val Back: ImageVector by lazy {
        icon("Back") {
            path(stroke = stroke, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Square, strokeLineJoin = StrokeJoin.Miter) {
                moveTo(14f, 5f); lineTo(7f, 12f); lineTo(14f, 19f)
                moveTo(8f, 12f); lineTo(20f, 12f)
            }
        }
    }

    val ChevronRight: ImageVector by lazy {
        icon("ChevronRight") {
            path(stroke = stroke, strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Square, strokeLineJoin = StrokeJoin.Miter) {
                moveTo(9f, 6f); lineTo(15f, 12f); lineTo(9f, 18f)
            }
        }
    }

    val Pin: ImageVector by lazy {
        icon("Pin") {
            path(stroke = stroke, strokeLineWidth = 1.6f, strokeLineJoin = StrokeJoin.Miter) {
                moveTo(8f, 4f); lineTo(16f, 4f); lineTo(15f, 10f); lineTo(18f, 13f)
                lineTo(6f, 13f); lineTo(9f, 10f); close()
                moveTo(12f, 13f); lineTo(12f, 21f)
            }
        }
    }

    val Edit: ImageVector by lazy {
        icon("Edit") {
            path(stroke = stroke, strokeLineWidth = 1.7f, strokeLineJoin = StrokeJoin.Miter) {
                moveTo(15.5f, 4.5f); lineTo(19.5f, 8.5f); lineTo(8.5f, 19.5f)
                lineTo(4.5f, 19.5f); lineTo(4.5f, 15.5f); close()
            }
        }
    }

    val Trash: ImageVector by lazy {
        icon("Trash") {
            path(stroke = stroke, strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Square, strokeLineJoin = StrokeJoin.Miter) {
                moveTo(4f, 6f); lineTo(20f, 6f)
                moveTo(9f, 3.5f); lineTo(15f, 3.5f)
                moveTo(6.5f, 6f); lineTo(7.5f, 20f); lineTo(16.5f, 20f); lineTo(17.5f, 6f)
                moveTo(10.5f, 10f); lineTo(10.5f, 16f)
                moveTo(13.5f, 10f); lineTo(13.5f, 16f)
            }
        }
    }

    val Copy: ImageVector by lazy {
        icon("Copy") {
            path(stroke = stroke, strokeLineWidth = 1.6f, strokeLineJoin = StrokeJoin.Miter) {
                moveTo(9f, 9f); lineTo(19f, 9f); lineTo(19f, 19f); lineTo(9f, 19f); close()
                moveTo(5f, 15f); lineTo(5f, 5f); lineTo(15f, 5f)
            }
        }
    }

    val Shield: ImageVector by lazy {
        icon("Shield") {
            path(stroke = stroke, strokeLineWidth = 1.6f, strokeLineJoin = StrokeJoin.Miter) {
                moveTo(12f, 3f); lineTo(19f, 6f); lineTo(19f, 12.5f)
                lineTo(12f, 21f); lineTo(5f, 12.5f); lineTo(5f, 6f); close()
                moveTo(12f, 8.5f); lineTo(12f, 14.5f)
            }
        }
    }

    val Eye: ImageVector by lazy {
        icon("Eye") {
            path(stroke = stroke, strokeLineWidth = 1.6f, strokeLineJoin = StrokeJoin.Miter) {
                moveTo(2.5f, 12f); lineTo(7.5f, 6.5f); lineTo(16.5f, 6.5f); lineTo(21.5f, 12f)
                lineTo(16.5f, 17.5f); lineTo(7.5f, 17.5f); close()
            }
            path(stroke = stroke, strokeLineWidth = 1.6f) {
                moveTo(12f, 9.5f)
                curveTo(13.38f, 9.5f, 14.5f, 10.62f, 14.5f, 12f)
                curveTo(14.5f, 13.38f, 13.38f, 14.5f, 12f, 14.5f)
                curveTo(10.62f, 14.5f, 9.5f, 13.38f, 9.5f, 12f)
                curveTo(9.5f, 10.62f, 10.62f, 9.5f, 12f, 9.5f)
                close()
            }
        }
    }

    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(block).build()
}
