package org.caojun.yitang

import org.caojun.yitang.domain.FareSpace
import org.caojun.yitang.domain.LatLng
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.Stop
import org.caojun.yitang.domain.TrainLeg
import org.caojun.yitang.ui.LegTitle
import org.caojun.yitang.ui.buildLegSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 展开详情的分段结构化输出。
 *
 * 文字不在这一层（都走 strings.xml），这里只断言结构：
 * 段类型、起终点、站数、首末班、中间站、票价等。
 */
class LegDetailTest {

    private val originName = "起点A"
    private val destName = "终点B"

    @Test
    fun `首末步行按上下文补起终点`() {
        val route = threeLegRoute(firstWalkM = 1000, firstWalkS = 900)
        val segments = buildLegSegments(route, originName, destName)
        assertEquals(3, segments.size)

        val firstWalk = segments[0]
        assertEquals(LegKind.WALK, firstWalk.kind)
        assertEquals(LegTitle.WALK, firstWalk.title)
        assertEquals("起点用传入的标签", originName, firstWalk.from)
        assertEquals("终点应指向下一段上车站+入口", "上车站 3号口", firstWalk.to)
        assertFalse(firstWalk.isTransferWalk)

        val transit = segments[1]
        assertEquals(LegTitle.LINE, transit.title)
        assertEquals("地铁1号线", transit.lineName)
        assertEquals("上车站 3号口", transit.from)
        assertEquals("下车站 A口", transit.to)
        assertEquals("via_num 3 + 下车站", 4, transit.stationCount)
        assertEquals("0530", transit.firstTrain)
        assertEquals("2300", transit.lastTrain)
    }

    @Test
    fun `末段步行指向终点`() {
        val route = threeLegRoute(firstWalkM = 1000, firstWalkS = 900)
        val last = buildLegSegments(route, originName, destName).last()
        assertEquals("下车站 A口", last.from)
        assertEquals(destName, last.to)
    }

    @Test
    fun `中间步行标成站内换乘`() {
        val route = Route.from(
            legs = listOf(
                walkLeg(500, 400, SH_ORIGIN.location, SH_DEST.location),
                transitLeg(
                    lineId = "A", lineName = "地铁4号线",
                    entrance = LatLng(121.4700, 31.2300),
                    exit = LatLng(121.4500, 31.2200),
                ),
                walkLeg(120, 96, SH_ORIGIN.location, SH_DEST.location),
                transitLeg(
                    lineId = "B", lineName = "地铁7号线",
                    entrance = LatLng(121.4500, 31.2200),
                    exit = LatLng(121.3200, 31.1940),
                ),
                walkLeg(200, 160, SH_ORIGIN.location, SH_DEST.location),
            ),
            durationS = 400 + 600 + 96 + 600 + 160,
            distanceM = 6000,
            fareYuan = 5.0,
            nightFlag = false,
        )
        val segments = buildLegSegments(route, originName, destName)
        assertEquals(5, segments.size)

        val transfer = segments[2]
        assertTrue("两段乘车之间应标站内换乘", transfer.isTransferWalk)
        assertEquals(LegTitle.TRANSFER, transfer.title)
        assertEquals("下车站 A口", transfer.from)
        assertEquals("上车站 3号口", transfer.to)
    }

    @Test
    fun `骑行段用规划时填好的起终点`() {
        val ride = walkLeg(1500, 360, SH_ORIGIN.location, SH_DEST.location).copy(
            kind = LegKind.RIDE,
            from = Stop.of(originName, SH_ORIGIN.location),
            to = Stop.of("中宁路4号口", SH_DEST.location),
        )
        val route = Route.from(
            legs = listOf(ride, transitLeg()),
            durationS = 360 + 600,
            distanceM = 8000,
            fareYuan = 5.0,
            nightFlag = false,
        )
        val segment = buildLegSegments(route, originName, destName).first()
        assertEquals(LegTitle.RIDE, segment.title)
        assertEquals(originName, segment.from)
        assertEquals("中宁路4号口", segment.to)
        assertEquals(1500, segment.distanceM)
    }

    @Test
    fun `没有出入口时只显示站名`() {
        val bus = transitLeg(lineId = "C", lineName = "18路").copy(
            lineType = "普通公交线路",
            boardingEntrance = null,
            alightingExit = null,
        )
        val route = Route.from(
            legs = listOf(bus),
            durationS = 600,
            distanceM = 3000,
            fareYuan = 2.0,
            nightFlag = false,
        )
        val segment = buildLegSegments(route, originName, destName).single()
        assertEquals("18路", segment.lineName)
        assertEquals("上车站", segment.from)
        assertEquals("下车站", segment.to)
    }

    @Test
    fun `中间站原样带出`() {
        val withVia = transitLeg().copy(
            viaStops = listOf(
                Stop("1", "南京西路", LatLng(121.46, 31.23)),
                Stop("2", "静安寺", LatLng(121.45, 31.22)),
            ),
        )
        val route = Route.from(
            legs = listOf(withVia),
            durationS = 600,
            distanceM = 3000,
            fareYuan = 3.0,
            nightFlag = false,
        )
        val segment = buildLegSegments(route, originName, destName).single()
        assertEquals(listOf("南京西路", "静安寺"), segment.viaStops)
        assertEquals(3, segment.stationCount)
    }

    @Test
    fun `火车段显示车次与票价`() {
        val train = TrainLeg(
            from = Stop.of("上海", SH_ORIGIN.location),
            to = Stop.of("苏州", SH_DEST.location),
            distanceM = 84000,
            durationS = 2820,
            polyline = emptyList(),
            tripNo = "G7024",
            trainType = "G字头的高铁火车",
            departTime = "1800",
            arriveTime = "1825",
            spaces = listOf(FareSpace("二等座", 41.0)),
        )
        val route = Route.from(
            legs = listOf(train),
            durationS = 2820,
            distanceM = 84000,
            fareYuan = 41.0,
            nightFlag = false,
        )
        val segment = buildLegSegments(route, originName, destName).single()
        assertEquals(LegTitle.LINE, segment.title)
        assertEquals("G7024", segment.lineName)
        assertEquals("上海 1800", segment.from)
        assertEquals("苏州 1825", segment.to)
        assertEquals(41.0, segment.fareYuan!!, 0.001)
    }

    @Test
    fun `纯步行路线首末都指向起终点`() {
        val route = Route.from(
            legs = listOf(walkLeg(800, 640, SH_ORIGIN.location, SH_DEST.location)),
            durationS = 640,
            distanceM = 800,
            fareYuan = 0.0,
            nightFlag = false,
        )
        val segment = buildLegSegments(route, originName, destName).single()
        assertEquals(originName, segment.from)
        assertEquals(destName, segment.to)
        assertEquals(LegTitle.WALK, segment.title)
    }
}
