package org.caojun.yitang

import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.Stop
import org.caojun.yitang.domain.TrainLeg
import org.caojun.yitang.domain.Vehicle
import org.caojun.yitang.ui.RouteLineBadge
import org.caojun.yitang.ui.RouteLineKind
import org.caojun.yitang.ui.TransportKind
import org.caojun.yitang.ui.badgeRows
import org.caojun.yitang.ui.formatFare
import org.caojun.yitang.ui.formatHhmm
import org.caojun.yitang.ui.routeLineBadges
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

    @Test
    fun `线路胶囊 地铁去前缀保留内外圈`() {
        val route = Route.from(
            legs = listOf(
                transitLeg(lineId = "M2", lineName = "地铁2号线(浦东1号2号航站楼--蟠祥路·国家会计学院)"),
                transitLeg(lineId = "M4", lineName = "地铁4号线外圈(宜山路--宜山路)"),
                transitLeg(lineId = "M11", lineName = "轨道交通11号线（嘉定北--迪士尼）"),
                transitLeg(lineId = "M4I", lineName = "地铁4号线内圈(宜山路--宜山路)"),
            ),
            durationS = 1800,
            distanceM = 12000,
            fareYuan = 6.0,
            nightFlag = false,
        )
        assertEquals(
            listOf(
                RouteLineBadge(RouteLineKind.METRO, "2"),
                RouteLineBadge(RouteLineKind.METRO, "4外圈"),
                RouteLineBadge(RouteLineKind.METRO, "11"),
                RouteLineBadge(RouteLineKind.METRO, "4内圈"),
            ),
            routeLineBadges(route),
        )
    }

    @Test
    fun `线路胶囊 公交去括号与路字`() {
        val route = Route.from(
            legs = listOf(
                transitLeg(
                    lineId = "B1",
                    lineName = "123路(人民广场--巴林路伊敏河路)",
                    vehicle = Vehicle.BUS,
                ),
                transitLeg(
                    lineId = "B2",
                    lineName = "公交71路(申昆路枢纽站--外滩)",
                    vehicle = Vehicle.BUS,
                ),
                transitLeg(lineId = "B3", lineName = "隧道六线(金桥--人民广场)", vehicle = Vehicle.BUS),
            ),
            durationS = 2400,
            distanceM = 15000,
            fareYuan = 4.0,
            nightFlag = false,
        )
        assertEquals(
            listOf(
                RouteLineBadge(RouteLineKind.BUS, "123"),
                RouteLineBadge(RouteLineKind.BUS, "71"),
                RouteLineBadge(RouteLineKind.BUS, "隧道六线"),
            ),
            routeLineBadges(route),
        )
    }

    @Test
    fun `线路胶囊 公交保留路后后缀和地名前缀`() {
        val route = Route.from(
            legs = listOf(
                transitLeg(
                    lineId = "B71Q",
                    lineName = "71路区间(黄陂北路--丰虹路)",
                    vehicle = Vehicle.BUS,
                ),
                transitLeg(
                    lineId = "BPD62",
                    lineName = "浦东62路(金桥路地铁站--东昌路渡口)",
                    vehicle = Vehicle.BUS,
                ),
            ),
            durationS = 2400,
            distanceM = 15000,
            fareYuan = 4.0,
            nightFlag = false,
        )
        assertEquals(
            listOf(
                RouteLineBadge(RouteLineKind.BUS, "71区间"),
                RouteLineBadge(RouteLineKind.BUS, "浦东62"),
            ),
            routeLineBadges(route),
        )
    }

    @Test
    fun `线路胶囊 按顺序列出所有线路并去重`() {
        val route = Route.from(
            legs = listOf(
                transitLeg(lineId = "M14", lineName = "地铁14号线(桂桥路--封浜)"),
                transitLeg(
                    lineId = "B71",
                    lineName = "71路(申昆路枢纽站--外滩)",
                    vehicle = Vehicle.BUS,
                ),
                transitLeg(
                    lineId = "M2",
                    lineName = "地铁2号线(浦东1号2号航站楼--蟠祥路·国家会计学院)",
                ),
                transitLeg(lineId = "M14R", lineName = "地铁14号线(封浜--桂桥路)"),
            ),
            durationS = 3600,
            distanceM = 20000,
            fareYuan = 7.0,
            nightFlag = false,
        )
        assertEquals(
            listOf(
                RouteLineBadge(RouteLineKind.METRO, "14"),
                RouteLineBadge(RouteLineKind.BUS, "71"),
                RouteLineBadge(RouteLineKind.METRO, "2"),
            ),
            routeLineBadges(route),
        )
    }

    @Test
    fun `线路胶囊 火车取车次 无乘车段回退步行`() {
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
        assertEquals(
            listOf(RouteLineBadge(RouteLineKind.TRAIN, "G7024")),
            routeLineBadges(train),
        )

        val walk = Route.from(
            legs = listOf(walkLeg(1000, 800, SH_ORIGIN.location, SH_DEST.location)),
            durationS = 800,
            distanceM = 1000,
            fareYuan = 0.0,
            nightFlag = false,
        )
        assertEquals(
            listOf(RouteLineBadge(RouteLineKind.WALK, "")),
            routeLineBadges(walk),
        )
    }

    @Test
    fun `线路胶囊 线路名为空时只回退类型`() {
        val route = Route.from(
            legs = listOf(
                transitLeg(lineId = "M", lineName = ""),
                transitLeg(lineId = "B", lineName = "公交", vehicle = Vehicle.BUS),
            ),
            durationS = 1200,
            distanceM = 8000,
            fareYuan = 4.0,
            nightFlag = false,
        )
        assertEquals(
            listOf(
                RouteLineBadge(RouteLineKind.METRO, ""),
                RouteLineBadge(RouteLineKind.BUS, ""),
            ),
            routeLineBadges(route),
        )
    }

    @Test
    fun `线路胶囊折行 放得下排一行`() {
        assertEquals(
            listOf(listOf(0, 1, 2)),
            badgeRows(listOf(30, 40, 20), maxWidth = 120, gap = 5),
        )
        assertEquals(emptyList<List<Int>>(), badgeRows(emptyList(), maxWidth = 100, gap = 5))
    }

    @Test
    fun `线路胶囊折行 放不下按整行贪心折行`() {
        // 40 + 10 + 40 = 90 放得下，再加 10 + 40 = 140 超出 100 → 第三枚折到第二行
        assertEquals(
            listOf(listOf(0, 1), listOf(2)),
            badgeRows(listOf(40, 40, 40), maxWidth = 100, gap = 10),
        )
        assertEquals(
            listOf(listOf(0, 1), listOf(2, 3)),
            badgeRows(listOf(30, 30, 30, 30), maxWidth = 75, gap = 10),
        )
    }

    @Test
    fun `线路胶囊折行 单枚超宽独占一行`() {
        assertEquals(
            listOf(listOf(0), listOf(1)),
            badgeRows(listOf(120, 30), maxWidth = 100, gap = 10),
        )
    }
}
