package jp.sellira.sellerlens.ui.ios

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * 自前で描いたアイコン(SF Symbols のデータは使わない)。座標は iOS 実画面の 3px = 1dp で、
 * 各アイコンの大きさ(dp)のまま使うと iOS と同じ大きさになる。色は Icon の tint で付ける。
 */
object IosIcons {
    /** 下部タブ「検索」。四隅の枠と中の縦線(30dp)。 */
    val BarcodeViewfinder: ImageVector by lazy {
        icon("BarcodeViewfinder", 30) {
            stroke(6f) {
                moveTo(12f, 31f); lineTo(12f, 23f); arcTo(9f, 9f, 0f, false, true, 21f, 14f); lineTo(28f, 14f)
                moveTo(57f, 14f); lineTo(64f, 14f); arcTo(9f, 9f, 0f, false, true, 73f, 23f); lineTo(73f, 31f)
                moveTo(73f, 59f); lineTo(73f, 66f); arcTo(9f, 9f, 0f, false, true, 64f, 75f); lineTo(57f, 75f)
                moveTo(28f, 75f); lineTo(21f, 75f); arcTo(9f, 9f, 0f, false, true, 12f, 66f); lineTo(12f, 59f)
            }
            fill {
                for ((x, w) in listOf(26f to 3f, 32f to 5f, 39f to 3f, 44f to 5f, 50f to 4f, 56f to 2.3f)) {
                    rect(x, 31f, x + w, 59f)
                }
            }
        }
    }

    /** 下部タブ「履歴」。箱の塗り(30dp)。 */
    val ShippingBoxFill: ImageVector by lazy {
        icon("ShippingBoxFill", 30) {
            fill {
                moveTo(33f, 14f); lineTo(43f, 9f); quadTo(46f, 7.5f, 49f, 9f); lineTo(78f, 25f); lineTo(64.5f, 32.5f); close()
                moveTo(13f, 25f); lineTo(28f, 16.5f); lineTo(60f, 34.5f); lineTo(45.5f, 43f); close()
                moveTo(11f, 29f); lineTo(43.5f, 47f); lineTo(43.5f, 82f); lineTo(14f, 65f); quadTo(11f, 63f, 11f, 59f); close()
                moveTo(48f, 47f); lineTo(80f, 29f); lineTo(80f, 59f); quadTo(80f, 63f, 77f, 65f); lineTo(48f, 82f); close()
            }
        }
    }

    /** 箱の線画(一括出品など。30dp)。 */
    val ShippingBox: ImageVector by lazy {
        icon("ShippingBox", 30) {
            stroke(4.6f) {
                moveTo(42f, 13f); quadTo(45f, 11.5f, 48f, 13f); lineTo(72f, 27f); quadTo(75f, 29f, 75f, 32f)
                lineTo(75f, 60f); quadTo(75f, 63f, 72f, 65f); lineTo(48f, 79f); quadTo(45f, 80.5f, 42f, 79f)
                lineTo(18f, 65f); quadTo(15f, 63f, 15f, 60f); lineTo(15f, 32f); quadTo(15f, 29f, 18f, 27f); close()
                moveTo(16f, 30f); lineTo(45f, 47f); lineTo(74f, 30f)
                moveTo(45f, 47f); lineTo(45f, 78f)
                moveTo(30f, 21f); lineTo(60f, 38f)
            }
        }
    }

    /** 下部タブ「仕入れ」。カートの塗り(30dp)。 */
    val CartFill: ImageVector by lazy { icon("CartFill", 30) { cart() } }

    /** 仕入れリストへの追加(cart.badge.plus)。22.7×18.2dp。 */
    val CartBadgePlus: ImageVector by lazy {
        traced("CartBadgePlus", width = 614f, height = 490f, unit = 9f) {
            stroke(46f) {
                moveTo(23f, 64f); lineTo(105f, 64f) // 持ち手
                moveTo(113f, 75f); lineTo(150f, 325f); quadTo(155f, 351f, 185f, 351f); lineTo(445f, 351f) // 側面と下の枠
            }
            stroke(44f, StrokeCap.Butt) { moveTo(128f, 114f); lineTo(352f, 114f) }
            fill {
                polygon(150f, 246f, 424f, 246f, 446f, 260f, 494f, 268f, 470f, 290f, 156f, 290f)
                circle(203f, 448f, 41f)
                circle(410f, 448f, 41f)
            }
            fill(PathFillType.EvenOdd) {
                circle(497f, 117f, 117f)
                plus(497f, 117f, 73f, 17f)
            }
        }
    }

    /** 下部タブ「設定」。歯車の塗り(30dp)。 */
    val GearFill: ImageVector by lazy {
        icon("GearFill", 30) {
            fill(PathFillType.EvenOdd) {
                fun x(r: Float, deg: Float) = 44f + r * cos(Math.toRadians(deg.toDouble())).toFloat()
                fun y(r: Float, deg: Float) = 45f + r * sin(Math.toRadians(deg.toDouble())).toFloat()
                for (i in 0 until 8) {
                    val a = i * 45f - 90f
                    if (i == 0) moveTo(x(27f, a - 15f), y(27f, a - 15f)) else lineTo(x(27f, a - 15f), y(27f, a - 15f))
                    lineTo(x(34f, a - 10.5f), y(34f, a - 10.5f))
                    quadTo(x(36.5f, a - 9.5f), y(36.5f, a - 9.5f), x(36.3f, a - 5f), y(36.3f, a - 5f))
                    lineTo(x(36.3f, a + 5f), y(36.3f, a + 5f))
                    quadTo(x(36.5f, a + 9.5f), y(36.5f, a + 9.5f), x(34f, a + 10.5f), y(34f, a + 10.5f))
                    lineTo(x(27f, a + 15f), y(27f, a + 15f))
                    quadTo(x(24f, a + 22.5f), y(24f, a + 22.5f), x(27f, a + 30f), y(27f, a + 30f))
                }
                close()
                circle(44f, 45f, 12f)
            }
        }
    }

    /** 進む行の「>」(7×12dp)。 */
    val ChevronRight: ImageVector by lazy {
        icon("ChevronRight", 7f, 12f) { stroke(6f) { moveTo(3f, 3f); lineTo(18f, 18f); lineTo(3f, 33f) } }
    }

    /** 戻るボタンの「‹」(11×19dp)。 */
    val ChevronLeft: ImageVector by lazy {
        icon("ChevronLeft", 11f, 19f) { stroke(8f) { moveTo(29f, 4f); lineTo(4f, 28.5f); lineTo(29f, 53f) } }
    }

    /** ポップアップで選ぶ値の右の上下の山形(10×14dp)。 */
    val ChevronUpDown: ImageVector by lazy {
        icon("ChevronUpDown", 10f, 14f) {
            stroke(4f) {
                moveTo(4f, 15f); lineTo(15f, 4f); lineTo(26f, 15f)
                moveTo(4f, 27f); lineTo(15f, 38f); lineTo(26f, 27f)
            }
        }
    }

    /** チェック(18dp)。 */
    val Checkmark: ImageVector by lazy {
        icon("Checkmark", 18) { stroke(8f) { moveTo(8f, 28.5f); lineTo(22f, 45f); lineTo(46f, 8.5f) } }
    }

    /** 細いチェック(連携で使える機能の一覧。14dp)。 */
    val CheckmarkThin: ImageVector by lazy {
        icon("CheckmarkThin", 14) { stroke(4f) { moveTo(6.5f, 22f); lineTo(17f, 35.5f); lineTo(35.5f, 6.5f) } }
    }

    /** 丸チェックの塗り(選択の印。22dp)。チェックは抜き。 */
    val CheckmarkCircleFill: ImageVector by lazy {
        icon("CheckmarkCircleFill", 22) {
            fill(PathFillType.EvenOdd) {
                circle(33f, 33f, 32f)
                // チェックの抜き(線の太さは直径の 8%、両端と下の角は丸い)。
                moveTo(18.5f, 36.5f); lineTo(27.2f, 47.1f)
                quadTo(29.2f, 48.8f, 31.4f, 46.9f)
                lineTo(47.1f, 22.5f)
                arcTo(2.6f, 2.6f, 0f, false, false, 42.7f, 19.7f)
                lineTo(28.9f, 41.1f)
                lineTo(22.5f, 33.3f)
                arcTo(2.6f, 2.6f, 0f, false, false, 18.5f, 36.5f)
                close()
            }
        }
    }

    /** ギザギザ丸のチェック(Pro の印。30×30dp の中に直径 24)。チェックは抜き。 */
    val CheckmarkSealFill: ImageVector by lazy {
        icon("CheckmarkSealFill", 30) {
            translated(-3f, -1f) {
                fill(PathFillType.EvenOdd) {
                    moveTo(37f, 19f)
                    lineTo(44.5f, 11.5f); quadTo(48f, 8.5f, 51.5f, 11.5f); lineTo(59f, 19f)
                    lineTo(69f, 19f); quadTo(75.5f, 19f, 75.5f, 26f); lineTo(75.5f, 35f)
                    lineTo(83f, 42.5f); quadTo(86f, 46f, 83f, 49.5f); lineTo(75.5f, 57f)
                    lineTo(75.5f, 66f); quadTo(75.5f, 73f, 69f, 73f); lineTo(59f, 73f)
                    lineTo(51.5f, 80.5f); quadTo(48f, 83.5f, 44.5f, 80.5f); lineTo(37f, 73f)
                    lineTo(27f, 73f); quadTo(21f, 73f, 21f, 66f); lineTo(21f, 57f)
                    lineTo(13f, 49.5f); quadTo(10f, 46f, 13f, 42.5f); lineTo(21f, 35f)
                    lineTo(21f, 26f); quadTo(21f, 19f, 27f, 19f); close()
                    polygon(33f, 49.5f, 37f, 46.5f, 44.5f, 55.5f, 59f, 32.5f, 63f, 35f, 46f, 61.5f, 43f, 61.5f)
                }
            }
        }
    }

    /** ゴミ箱(30dp)。 */
    val Trash: ImageVector by lazy {
        icon("Trash", 30) {
            translated(-2f, -2f) {
                stroke(4.6f) {
                    moveTo(18f, 26f); lineTo(76f, 26f)
                    moveTo(36f, 25f); lineTo(36f, 18f); quadTo(36f, 14f, 41f, 14f); lineTo(53f, 14f); quadTo(58f, 14f, 58f, 18f); lineTo(58f, 25f)
                    moveTo(25f, 28f); lineTo(28f, 75f); quadTo(28.5f, 81f, 35f, 81f); lineTo(59f, 81f); quadTo(65.5f, 81f, 66f, 75f); lineTo(69f, 28f)
                }
                stroke(3.6f) {
                    moveTo(37f, 37f); lineTo(38f, 70f)
                    moveTo(47f, 37f); lineTo(47f, 70f)
                    moveTo(57f, 37f); lineTo(56f, 70f)
                }
            }
        }
    }

    /** 表(30dp)。 */
    val TableCells: ImageVector by lazy {
        icon("TableCells", 30) {
            stroke(4.6f) {
                roundRect(11f, 18f, 79f, 72f, 7f)
                moveTo(11f, 36f); lineTo(79f, 36f)
                moveTo(11f, 54f); lineTo(79f, 54f)
                moveTo(45f, 18f); lineTo(45f, 72f)
            }
        }
    }

    /** 証明書(出品。30dp)。 */
    val Certificate: ImageVector by lazy {
        icon("Certificate", 30) {
            stroke(4.6f) {
                moveTo(40f, 64f); lineTo(27f, 64f); quadTo(21f, 64f, 21f, 58f); lineTo(21f, 31f); quadTo(21f, 25f, 27f, 25f)
                lineTo(63f, 25f); quadTo(69f, 25f, 69f, 31f); lineTo(69f, 58f); quadTo(69f, 62f, 65f, 64f)
                moveTo(28f, 36f); lineTo(61f, 36f)
                moveTo(28f, 45f); lineTo(37f, 45f)
                moveTo(28f, 54f); lineTo(34f, 54f)
                moveTo(62f, 60f); lineTo(62f, 74f); lineTo(53f, 70f); lineTo(44f, 74f); lineTo(44f, 60f)
                circle(53f, 53f, 9f)
            }
        }
    }

    /** 折れ線グラフ(軸と右上がりの矢印。順位の印。12×11dp)。 */
    val ChartLineUptrend: ImageVector by lazy {
        icon("ChartLineUptrend", 34f / 3, 30f / 3) {
            stroke(2.6f) {
                moveTo(1.5f, 1.5f); lineTo(1.5f, 28.5f); lineTo(32.5f, 28.5f)
                moveTo(3f, 19f); lineTo(10f, 12f); lineTo(18f, 19f); lineTo(28f, 8f)
            }
            fill { polygon(22f, 6f, 33.5f, 3f, 31f, 15f) }
        }
    }

    /** バーコードの印(小。JAN の前。11×11dp)。 */
    val BarcodeSmall: ImageVector by lazy {
        icon("BarcodeSmall", 11f, 11f) {
            stroke(2.6f) {
                moveTo(1.5f, 10f); lineTo(1.5f, 6f); quadTo(1.5f, 1.5f, 6f, 1.5f); lineTo(10f, 1.5f)
                moveTo(23f, 1.5f); lineTo(27f, 1.5f); quadTo(31.5f, 1.5f, 31.5f, 6f); lineTo(31.5f, 10f)
                moveTo(31.5f, 23f); lineTo(31.5f, 27f); quadTo(31.5f, 31.5f, 27f, 31.5f); lineTo(23f, 31.5f)
                moveTo(10f, 31.5f); lineTo(6f, 31.5f); quadTo(1.5f, 31.5f, 1.5f, 27f); lineTo(1.5f, 23f)
            }
            fill { for (x in listOf(9f, 13f, 17f, 21f)) rect(x, 10f, x + 2f, 23f) }
        }
    }

    /** 進む印の細い「>」(ボタンの中の chevron.right。5.7×10.3dp)。 */
    val ChevronRightCaption: ImageVector by lazy {
        icon("ChevronRightCaption", 17f / 3, 31f / 3) {
            stroke(2.8f) { moveTo(1.5f, 1.5f); lineTo(15.5f, 15.5f); lineTo(1.5f, 29.5f) }
        }
    }

    /** 鎖(link)。斜めの2つの輪。18dp。 */
    val Link: ImageVector by lazy {
        traced("Link", width = 540f, height = 540f, unit = 10f) {
            stroke(43f, StrokeCap.Butt) {
                // 右上の輪
                moveTo(418f, 305f); lineTo(490f, 232f)
                curveTo(535f, 185f, 530f, 105f, 478f, 58f)
                curveTo(428f, 12f, 352f, 12f, 303f, 58f)
                lineTo(205f, 156f)
                curveTo(160f, 205f, 165f, 280f, 205f, 320f)
                curveTo(228f, 343f, 250f, 355f, 280f, 358f)
                // 左下の輪
                moveTo(260f, 185f)
                curveTo(292f, 188f, 315f, 200f, 335f, 220f)
                curveTo(378f, 265f, 378f, 335f, 335f, 380f)
                lineTo(237f, 482f)
                curveTo(190f, 528f, 112f, 528f, 63f, 482f)
                curveTo(15f, 435f, 12f, 358f, 55f, 312f)
                lineTo(125f, 240f)
            }
        }
    }

    /** カメラ(camera.fill)。40.8×31.7dp。 */
    val CameraFill: ImageVector by lazy {
        traced("CameraFill", width = 734f, height = 570f, unit = 6f) {
            fill(PathFillType.EvenOdd) {
                moveTo(0f, 152f)
                curveTo(0f, 100f, 30f, 72f, 82f, 72f)
                lineTo(180f, 72f)
                curveTo(215f, 72f, 228f, 60f, 245f, 32f)
                curveTo(262f, 8f, 275f, 0f, 305f, 0f)
                lineTo(429f, 0f)
                curveTo(459f, 0f, 472f, 8f, 489f, 32f)
                curveTo(506f, 60f, 519f, 72f, 554f, 72f)
                lineTo(652f, 72f)
                curveTo(704f, 72f, 734f, 100f, 734f, 152f)
                lineTo(734f, 490f)
                curveTo(734f, 542f, 704f, 570f, 652f, 570f)
                lineTo(82f, 570f)
                curveTo(30f, 570f, 0f, 542f, 0f, 490f)
                close()
                circle(366f, 318f, 163f)
                circle(366f, 318f, 117f)
                circle(618f, 192f, 37f)
            }
        }
    }

    /** 輪郭の歯車(gear)。24の歯と3本の支え。19dp。 */
    val Gear: ImageVector by lazy {
        traced("Gear", width = 684f, height = 684f, unit = 12f) {
            val c = 342f
            fun x(r: Float, deg: Float) = c + r * cos(Math.toRadians(deg.toDouble())).toFloat()
            fun y(r: Float, deg: Float) = c + r * sin(Math.toRadians(deg.toDouble())).toFloat()
            fill(PathFillType.EvenOdd) {
                moveTo(x(296f, -7.5f), y(296f, -7.5f))
                for (i in 0 until 24) {
                    val a = i * 15f
                    lineTo(x(292f, a - 5.5f), y(292f, a - 5.5f))
                    lineTo(x(340f, a - 2f), y(340f, a - 2f))
                    lineTo(x(340f, a + 2f), y(340f, a + 2f))
                    lineTo(x(292f, a + 5.5f), y(292f, a + 5.5f))
                }
                close()
                circle(c, c, 248f)
            }
            stroke(46f, StrokeCap.Butt) {
                for (deg in listOf(0f, 120f, 240f)) {
                    moveTo(x(28f, deg), y(28f, deg)); lineTo(x(260f, deg), y(260f, deg))
                }
            }
            stroke(28f) { circle(c, c, 30f) }
        }
    }

    /** 警告の三角(exclamationmark.triangle.fill)。27×24.6dp。 */
    val WarningTriangle: ImageVector by lazy {
        traced("WarningTriangle", width = 648f, height = 591f, unit = 8f) {
            fill(PathFillType.EvenOdd) {
                moveTo(254f, 40f)
                curveTo(286f, -13f, 364f, -13f, 396f, 40f)
                lineTo(634f, 455f)
                curveTo(668f, 516f, 630f, 591f, 560f, 591f)
                lineTo(88f, 591f)
                curveTo(18f, 591f, -20f, 516f, 14f, 455f)
                close()
                // 感嘆符の抜き
                moveTo(288f, 205f)
                curveTo(288f, 157f, 360f, 157f, 360f, 205f)
                lineTo(360f, 345f)
                curveTo(360f, 392f, 288f, 392f, 288f, 345f)
                close()
                circle(324f, 450f, 40f)
            }
        }
    }

    /** 待ち時間の時計(clock.arrow.circlepath)。iOS の見本画像が無いので形は推定。18dp。 */
    val ClockArrow: ImageVector by lazy {
        icon("ClockArrow", 18) {
            stroke(4.8f) {
                // 左上が切れた円(12時の手前から反時計回りの矢印)
                moveTo(9f, 24f)
                arcTo(20f, 20f, 0f, true, true, 11.5f, 38f)
                moveTo(29f, 16f); lineTo(29f, 28f); lineTo(37f, 33f)
            }
            fill { polygon(1.5f, 20f, 17f, 21f, 8f, 33f) }
        }
    }

    /** 虫眼鏡(検索欄。20dp)。 */
    val Magnifier: ImageVector by lazy {
        icon("Magnifier", 20) {
            stroke(5.6f) {
                circle(25f, 25f, 19f)
                moveTo(39f, 39f); lineTo(53f, 53f)
            }
        }
    }

    /** 丸プラスの線画(30dp)。 */
    val PlusCircle: ImageVector by lazy {
        icon("PlusCircle", 30) {
            stroke(4.6f) {
                circle(45f, 45f, 32f)
                moveTo(45f, 30f); lineTo(45f, 60f)
                moveTo(30f, 45f); lineTo(60f, 45f)
            }
        }
    }

    /** 「追加」の行の細い「+」(28dp の枠の中に 17dp)。 */
    val PlusThin: ImageVector by lazy {
        icon("PlusThin", 28) { stroke(5f) { moveTo(42f, 17.5f); lineTo(42f, 66.5f); moveTo(17.5f, 42f); lineTo(66.5f, 42f) } }
    }

    /** 丸プラスの塗り(仕入先の追加。17dp)。 */
    val PlusCircleFill: ImageVector by lazy {
        icon("PlusCircleFill", 17) {
            fill(PathFillType.EvenOdd) {
                circle(25.5f, 25.5f, 25.5f)
                plus(25.5f, 25.5f, 12f, 2.6f)
            }
        }
    }

    /** 編集中の行の削除の印(赤い丸に白い横線。22dp)。線は抜き。 */
    val MinusCircleFill: ImageVector by lazy {
        icon("MinusCircleFill", 22) {
            fill(PathFillType.EvenOdd) {
                circle(33f, 33f, 32f)
                rect(17f, 30f, 49f, 36f)
            }
        }
    }

    /** 編集中の行の並べ替えの取っ手(3本線。22dp)。 */
    val DragHandle: ImageVector by lazy {
        icon("DragHandle", 22) {
            stroke(4.2f) {
                for (y in listOf(20f, 33f, 46f)) {
                    moveTo(5f, y); lineTo(61f, y)
                }
            }
        }
    }

    /** 未選択の丸(22dp)。 */
    val Circle: ImageVector by lazy { icon("Circle", 22) { stroke(4f) { circle(33f, 33f, 30f) } } }

    /** 画像が無い・読めないときの絵(山と丸の入った横長の枠。50×39dp)。 */
    val Photo: ImageVector by lazy {
        icon("Photo", 50f, 39f) {
            stroke(9f) {
                roundRect(5f, 5f, 145f, 112f, 16f)
                moveTo(8f, 96f); lineTo(42f, 64f); lineTo(70f, 90f); lineTo(100f, 58f); lineTo(142f, 96f)
            }
            fill { circle(52f, 36f, 11f) }
        }
    }

    /** 仕入れが0件のときの大きい「カートに追加」(64×52dp。iOS の 48pt の記号の実寸)。 */
    val CartBadgePlusLarge: ImageVector by lazy {
        icon("CartBadgePlusLarge", 64f, 52f) {
            stroke(10f) {
                moveTo(7f, 17f); lineTo(33f, 17f); lineTo(46f, 97f); quadTo(48f, 110f, 62f, 110f); lineTo(141f, 110f)
                moveTo(43f, 34f); lineTo(105f, 34f)
                moveTo(50f, 85f); lineTo(138f, 85f); quadTo(146f, 85f, 149f, 78f)
            }
            fill {
                circle(63f, 138f, 11.5f)
                circle(129f, 138f, 11.5f)
            }
            fill(PathFillType.EvenOdd) {
                circle(154f, 36f, 36f)
                plus(154f, 36f, 22f, 4.5f)
            }
        }
    }

    /** 開閉の行の閉じた印「>」(7.5×14.5dp。本文と同じ色で使う)。 */
    val DisclosureRight: ImageVector by lazy {
        icon("DisclosureRight", 7.5f, 14.5f) { stroke(6.6f) { moveTo(3.5f, 3.5f); lineTo(19f, 21.75f); lineTo(3.5f, 40f) } }
    }

    /** 開閉の行の開いた印「v」(13×8dp)。 */
    val DisclosureDown: ImageVector by lazy {
        icon("DisclosureDown", 13f, 8f) { stroke(6.6f) { moveTo(3.5f, 3.5f); lineTo(19.5f, 20f); lineTo(35.5f, 3.5f) } }
    }

    /** 見出しの保存のチェック(22dp)。 */
    val CheckmarkToolbar: ImageVector by lazy {
        icon("CheckmarkToolbar", 22) { stroke(6f) { moveTo(7f, 37f); lineTo(24f, 58f); lineTo(58f, 7f) } }
    }

    /** 稲妻(bolt.fill)。11.7×18.7dp。 */
    val Bolt: ImageVector by lazy {
        traced("Bolt", width = 350f, height = 560f, unit = 10f) {
            fill {
                moveTo(234f, 10f); quadTo(250f, 0f, 265f, 8f); quadTo(271f, 16f, 267f, 30f); lineTo(195f, 230f); lineTo(336f, 230f)
                quadTo(352f, 234f, 350f, 248f); quadTo(350f, 256f, 345f, 262f); lineTo(118f, 550f); quadTo(100f, 566f, 83f, 556f)
                quadTo(78f, 548f, 82f, 532f); lineTo(159f, 330f); lineTo(14f, 330f); quadTo(0f, 326f, 0f, 314f)
                quadTo(0f, 306f, 6f, 298f); close()
            }
        }
    }

    // Material のアイコンで十分近いもの。
    val Plus: ImageVector get() = Icons.Filled.Add
    val Lock: ImageVector get() = Icons.Filled.Lock
    val Warning: ImageVector get() = Icons.Filled.Warning
    val ArrowUpRight: ImageVector get() = Icons.Filled.NorthEast
}

private val Ink = SolidColor(Color.Black)

/** 正方形のアイコン。座標は 1dp = 3。 */
private fun icon(name: String, size: Int, block: ImageVector.Builder.() -> Unit) =
    icon(name, size.toFloat(), size.toFloat(), block)

private fun icon(name: String, width: Float, height: Float, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(name, width.dp, height.dp, width * 3f, height * 3f).apply(block).build()

/** iOS の実画面をなぞった形。座標は切り抜きを [unit] 倍に拡大した画素(1dp = 3×unit)。 */
private fun traced(name: String, width: Float, height: Float, unit: Float, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(name, (width / unit / 3).dp, (height / unit / 3).dp, width, height).apply(block).build()

private fun ImageVector.Builder.fill(type: PathFillType = PathFillType.NonZero, block: PathBuilder.() -> Unit) {
    path(fill = Ink, pathFillType = type, pathBuilder = block)
}

private fun ImageVector.Builder.stroke(width: Float, cap: StrokeCap = StrokeCap.Round, block: PathBuilder.() -> Unit) {
    path(
        stroke = Ink,
        strokeLineWidth = width,
        strokeLineCap = cap,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = block,
    )
}

private fun ImageVector.Builder.translated(x: Float, y: Float, block: ImageVector.Builder.() -> Unit) {
    group(translationX = x, translationY = y) { block() }
}

private fun ImageVector.Builder.cart() {
    stroke(5.6f) {
        moveTo(8f, 16.5f); lineTo(21f, 16.5f); quadTo(23.5f, 16.5f, 23.8f, 19f); lineTo(27f, 53f)
        quadTo(27.8f, 61.5f, 35f, 61.5f); lineTo(72f, 61.5f)
    }
    fill {
        moveTo(24f, 22f); lineTo(81.5f, 22f); quadTo(83.5f, 22f, 83.3f, 24f); lineTo(80.5f, 44f)
        quadTo(79.5f, 52f, 71f, 52f); lineTo(27f, 52f); close()
        circle(35.5f, 75f, 5.8f)
        circle(67f, 75f, 5.8f)
    }
}

private fun PathBuilder.rect(left: Float, top: Float, right: Float, bottom: Float) {
    moveTo(left, top); lineTo(right, top); lineTo(right, bottom); lineTo(left, bottom); close()
}

private fun PathBuilder.roundRect(left: Float, top: Float, right: Float, bottom: Float, r: Float) {
    moveTo(left + r, top); lineTo(right - r, top); quadTo(right, top, right, top + r)
    lineTo(right, bottom - r); quadTo(right, bottom, right - r, bottom)
    lineTo(left + r, bottom); quadTo(left, bottom, left, bottom - r)
    lineTo(left, top + r); quadTo(left, top, left + r, top); close()
}

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float, clockwise: Boolean = true) {
    moveTo(cx - r, cy)
    arcTo(r, r, 0f, false, clockwise, cx + r, cy)
    arcTo(r, r, 0f, false, clockwise, cx - r, cy)
    close()
}

private fun PathBuilder.plus(cx: Float, cy: Float, half: Float, w: Float) {
    polygon(
        cx - w, cy - half, cx + w, cy - half, cx + w, cy - w, cx + half, cy - w, cx + half, cy + w, cx + w, cy + w,
        cx + w, cy + half, cx - w, cy + half, cx - w, cy + w, cx - half, cy + w, cx - half, cy - w, cx - w, cy - w,
    )
}

private fun PathBuilder.polygon(vararg p: Float) {
    moveTo(p[0], p[1])
    for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1])
    close()
}
