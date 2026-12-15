package org.caojun.yitang

import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.Stop
import org.caojun.yitang.domain.TrainLeg
import org.caojun.yitang.domain.Vehicle
import org.caojun.yitang.ui.TransportKind
import org.caojun.yitang.ui.formatFare
import org.caojun.yitang.ui.formatHhmm
import org.caojun.yitang.ui.transportKind
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 纯数值格式化。文字类格式化已迁到 strings.xml，由 UI 渲染，不在这里测。
 */
class RouteVisualsTest {

    @Test
    fun `HHMM 转时刻`() {
        assertEquals("05:37", formatHhmm("0537"))
        assertEquals("23:00", formatHhmm("2300"))
        assertEquals("", formatHhmm(""))
        assertEquals("abc", formatHhmm("abc"))
    }

    @Test
    fun `票价去掉多余小数`() {
        assertEquals("21", formatFare(21.0))
        assertEquals("7.5", formatFare(7.5))
        assertEquals("0", formatFare(0.0))
    }

    @Test
    fun `纯地铁与纯公交方案的类型`() {
        assertEquals(
            TransportKind.METRO,
            transportKind(threeLegRoute(firstWalkM = 900, firstWalkS = 800)),
        )
        assertEquals(
            TransportKind.BUS,
            transportKind(
                threeLegRoute(firstWalkM = 900, firstWalkS = 800, vehicle = Vehicle.BUS)
            ),
        )
    }

    @Test
    fun `地铁加公交混合方案的类型`() {
        val mixed = Route.from(
            legs = listOf(
                transitLeg(lineId = "M1"),
                transitLeg(lineId = "B1", vehicle = Vehicle.BUS),
            ),
            durationS = 1200,
            distanceM = 9000,
            fareYuan = 4.0,
            nightFlag = false,
        )
        assertEquals(TransportKind.METRO_BUS, transportKind(mixed))
    }

    @Test
    fun `火车与纯步行方案的类型`() {
        val train = Route.from(
            legs = listOf(
                TrainLeg(
                    from = Stop.of("上海", SH_ORIGIN.location),
                    to = Stop.of("苏州", SH_DEST.location),
                    distanceM = 84000,
                    durationS = 2820,
                    polyline = emptyList(),
                    tripNo = "G7024",
                    trainType = "G字头的高铁火车",
                    departTime = "1800",
                    arriveTime = "1825",
                    spaces = emptyList(),
                )
            ),
            durationS = 2820,
            distanceM = 84000,
            fareYuan = 41.0,
            nightFlag = false,
        )
        assertEquals(TransportKind.TRAIN, transportKind(train))

        val walk = Route.from(
            legs = listOf(walkLeg(500, 400, SH_ORIGIN.location, SH_DEST.location)),
            durationS = 400,
            distanceM = 500,
            fareYuan = 0.0,
            nightFlag = false,
        )
        assertEquals(TransportKind.WALK, transportKind(walk))
    }
}
