package com.yunchong.reader.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class GestureResolverTest {

    private val width = 1200
    private val height = 2400
    private val edge = 60f

    private fun tap(x: Float, y: Float) = GestureResolver.resolveTap(x, y, width, height, edge)

    @Test
    fun `center block opens menu`() {
        assertEquals(GestureIntent.Tap(TapZone.MENU), tap(600f, 1200f))
        assertEquals(GestureIntent.Tap(TapZone.MENU), tap(400f, 800f))
        assertEquals(GestureIntent.Tap(TapZone.MENU), tap(800f, 1600f))
    }

    @Test
    fun `top area is previous page`() {
        assertEquals(GestureIntent.Tap(TapZone.PREVIOUS), tap(600f, 10f))
        assertEquals(GestureIntent.Tap(TapZone.PREVIOUS), tap(600f, 400f))
    }

    @Test
    fun `left side is previous page`() {
        assertEquals(GestureIntent.Tap(TapZone.PREVIOUS), tap(10f, 1200f))
        assertEquals(GestureIntent.Tap(TapZone.PREVIOUS), tap(200f, 1500f))
    }

    @Test
    fun `bottom area is next page`() {
        assertEquals(GestureIntent.Tap(TapZone.NEXT), tap(600f, 2300f))
        assertEquals(GestureIntent.Tap(TapZone.NEXT), tap(600f, 1900f))
    }

    @Test
    fun `right side is next page - the 互 shape`() {
        assertEquals(GestureIntent.Tap(TapZone.NEXT), tap(1150f, 1200f))
        assertEquals(GestureIntent.Tap(TapZone.NEXT), tap(1000f, 900f))
        // 右下角也是下一页
        assertEquals(GestureIntent.Tap(TapZone.NEXT), tap(1150f, 2300f))
    }

    @Test
    fun `edge taps still turn pages instead of being dead`() {
        // 左侧边缘单击 = 上一页（不再是死区）
        assertEquals(GestureIntent.Tap(TapZone.PREVIOUS), tap(5f, 1200f))
        // 右侧边缘单击 = 下一页
        assertEquals(GestureIntent.Tap(TapZone.NEXT), tap(1195f, 1200f))
    }

    @Test
    fun `edge drag resolves only for vertical movement`() {
        assertEquals(EdgeDrag.LEFT, GestureResolver.resolveEdgeDrag(10f, width, edge, 2f, 200f))
        assertEquals(EdgeDrag.RIGHT, GestureResolver.resolveEdgeDrag(1190f, width, edge, 2f, 200f))
        assertEquals(EdgeDrag.NONE, GestureResolver.resolveEdgeDrag(600f, width, edge, 2f, 200f))
        // 横向为主的拖动不算边缘手势
        assertEquals(EdgeDrag.NONE, GestureResolver.resolveEdgeDrag(10f, width, edge, 200f, 10f))
    }

    @Test
    fun `invalid size yields none`() {
        assertEquals(GestureIntent.None, GestureResolver.resolveTap(0f, 0f, 0, 0, edge))
    }
}
