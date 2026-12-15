package org.caojun.yitang

import org.caojun.yitang.domain.LatLng
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.Vehicle
import org.caojun.yitang.ui.legBoundaryPoint
import org.caojun.yitang.ui.transferPoints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapPointTest {

    private fun route(legs: List<org.caojun.yitang.domain.Leg>) = Route.from(
        legs = legs,
        durationS = 1200,
        distanceM = 8000,
        fareYuan = 5.0,
        nightFlag = false,
    )

    @Test
    fun `直达方案没有换乘点`() {
        val direct = route(listOf(transitLeg(lineId = "M1")))
        assertTrue(transferPoints(direct).isEmpty())
    }

    @Test
    fun `地铁换乘点取前一段出站口与站名`() {
        val exit = LatLng(121.4550, 31.2100)
        val first = transitLeg(
            lineId = "M1",
            exit = exit,
        )
        val second = transitLeg(lineId = "M2")
        val withTransfer = route(
            listOf(
                walkLeg(300, 240, SH_ORIGIN.location, LatLng(121.4700, 31.2300)),
                first,
                walkLeg(120, 96, LatLng(121.3200, 31.1940), LatLng(121.3200, 31.1940)),
                second,
            )
        )
        val points = transferPoints(withTransfer)
        assertEquals(1, points.size)
        assertEquals(exit, points.single().location)
        assertEquals("下车站", points.single().name)
    }

    @Test
    fun `公交换乘点回退到站中心`() {
        val first = transitLeg(
            lineId = "B1",
            from = LatLng(121.4700, 31.2300),
            to = LatLng(121.4000, 31.2100),
            entrance = null,
            exit = null,
            vehicle = Vehicle.BUS,
        )
        val second = transitLeg(
            lineId = "B2",
            from = LatLng(121.4000, 31.2100),
            to = LatLng(121.3200, 31.1940),
            entrance = null,
            exit = null,
            vehicle = Vehicle.BUS,
        )
        val transfer = route(
            listOf(
                first,
                walkLeg(80, 64, LatLng(121.4000, 31.2100), LatLng(121.4000, 31.2100)),
                second,
            )
        )
        val points = transferPoints(transfer)
        assertEquals(1, points.size)
        assertEquals(LatLng(121.4000, 31.2100), points.single().location)
        assertEquals("下车站", points.single().name)
    }

    @Test
    fun `相同位置的换乘点去重`() {
        // 连续三段乘车，前两段的下车站都在默认位置，应去重成一个换乘点
        val legs = listOf(
            transitLeg(lineId = "A"),
            transitLeg(lineId = "B"),
            transitLeg(lineId = "C"),
        )
        assertEquals(1, transferPoints(route(legs)).size)
    }

    @Test
    fun `步行到地铁的衔接点取步行终点与上车站名`() {
        val mid = LatLng(121.4700, 31.2300)
        val r = route(
            listOf(
                walkLeg(300, 240, SH_ORIGIN.location, mid),
                transitLeg(lineId = "M1"),
            )
        )
        val point = legBoundaryPoint(r, 0)
        assertEquals(mid, point?.location)
        assertEquals("上车站", point?.name)
    }

    @Test
    fun `地铁到步行的衔接点取出站口与下车站名`() {
        val exit = LatLng(121.4550, 31.2100)
        val r = route(
            listOf(
                transitLeg(lineId = "M1", exit = exit),
                walkLeg(200, 160, LatLng(121.4550, 31.2100), SH_DEST.location),
            )
        )
        val point = legBoundaryPoint(r, 0)
        assertEquals(exit, point?.location)
        assertEquals("下车站", point?.name)
    }

    @Test
    fun `地铁到地铁的衔接点取前一段出站口`() {
        val r = route(
            listOf(
                transitLeg(lineId = "M1"),
                transitLeg(lineId = "M2"),
            )
        )
        val point = legBoundaryPoint(r, 0)
        assertEquals(LatLng(121.319772, 31.194152), point?.location)
        assertEquals("下车站", point?.name)
    }

    @Test
    fun `下标越界或坐标无效时返回 null`() {
        val direct = route(listOf(transitLeg(lineId = "M1")))
        assertNull(legBoundaryPoint(direct, 0))
        assertNull(legBoundaryPoint(direct, -1))

        val zero = LatLng(0.0, 0.0)
        val invalid = route(
            listOf(
                transitLeg(
                    lineId = "M1",
                    from = zero,
                    to = zero,
                    entrance = null,
                    exit = null,
                    vehicle = Vehicle.BUS,
                ),
                transitLeg(
                    lineId = "M2",
                    from = zero,
                    to = zero,
                    entrance = null,
                    exit = null,
                    vehicle = Vehicle.BUS,
                ),
            )
        )
        assertNull(legBoundaryPoint(invalid, 0))
    }
}
