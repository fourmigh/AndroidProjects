package org.caojun.yitang

import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.LatLng
import org.caojun.yitang.domain.PlanTag
import org.caojun.yitang.domain.PlannerConfig
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.Scorer
import org.caojun.yitang.domain.ScoredRoute
import org.caojun.yitang.domain.Stop
import org.caojun.yitang.domain.TransitLeg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 评分与去重。
 *
 * 等效时间公式（默认配置）：
 * ```
 * 等效时间 = 总时长 + 步行秒×1.5 + 换乘×240 + 票价元×18 + 有骑行?120:0
 * ```
 */
class ScorerTest {

    private val config = PlannerConfig()

    // ---------- 等效时间 ----------

    @Test
    fun `默认配置下的等效时间`() {
        // threeLegRoute 默认：900+1000+80 = 1980s，步行 900+80 = 980s，0 换乘，5 元
        val route = threeLegRoute(firstWalkM = 1000, firstWalkS = 900, fare = 5.0)
        assertEquals(1980, route.durationS)
        assertEquals(3540.0, Scorer.equivalentSeconds(route, config), 0.001)
    }

    @Test
    fun `步行时长只统计步行段`() {
        val route = threeLegRoute(firstWalkM = 1000, firstWalkS = 900)
        // 900（首段）+ 80（末段），乘车段的 1000s 不算
        assertEquals(980, Scorer.walkSeconds(route))
        assertFalse(Scorer.hasRide(route))
        assertEquals("单段乘车不算换乘", 0, route.transfers)
    }

    @Test
    fun `每次换乘罚600秒`() {
        val twoTransit = Route.from(
            legs = listOf(
                walkLeg(500, 400, SH_ORIGIN.location, SH_DEST.location),
                transitLeg(lineId = "A", durationS = 600),
                transitLeg(lineId = "B", durationS = 700),
            ),
            durationS = 1700,
            distanceM = 5000,
            fareYuan = 7.0,
            nightFlag = false,
        )
        assertEquals("两段乘车 = 1 次换乘", 1, twoTransit.transfers)
        // 1700 + 400×1.5 + 1×600 + 7×18 = 1700+600+600+126 = 3026
        assertEquals(3026.0, Scorer.equivalentSeconds(twoTransit, config), 0.001)
    }

    @Test
    fun `骑行接驳计入120秒风险罚时`() {
        // 只有骑行段、没有步行段 → 步行罚时为 0，能干净地隔离出风险罚时
        val rideRoute = Route.from(
            legs = listOf(rideOnlyLeg(), transitLeg(durationS = 1000)),
            durationS = 1400,
            distanceM = 6500,
            fareYuan = 5.0,
            nightFlag = false,
        )
        assertTrue(Scorer.hasRide(rideRoute))
        assertEquals("骑行段不算步行", 0, Scorer.walkSeconds(rideRoute))
        // 总时长 1400 + 步行 0 + 换乘 0 + 票价 5×18=90 + 风险 120 = 1610
        assertEquals(1610.0, Scorer.equivalentSeconds(rideRoute, config), 0.001)

        // 把风险罚时调成 0，差值就是那 120
        val noRisk = config.copy(rideRiskPenaltyS = 0)
        assertEquals(
            120.0,
            Scorer.equivalentSeconds(rideRoute, config) -
                Scorer.equivalentSeconds(rideRoute, noRisk),
            0.001,
        )
    }

    @Test
    fun `步行方案不计风险罚时`() {
        val walkRoute = Route.from(
            legs = listOf(
                walkLeg(1500, 400, SH_ORIGIN.location, SH_DEST.location),
                transitLeg(durationS = 1000),
            ),
            durationS = 1400,
            distanceM = 6500,
            fareYuan = 5.0,
            nightFlag = false,
        )
        assertFalse(Scorer.hasRide(walkRoute))
        // 1400 + 400×1.5 + 0 + 90 + 0 = 2090
        assertEquals(2090.0, Scorer.equivalentSeconds(walkRoute, config), 0.001)
    }

    @Test
    fun `调大步行权重会拉大步行方案的劣势`() {
        val route = threeLegRoute(firstWalkM = 1000, firstWalkS = 900)
        val lenient = config.copy(walkTimeWeight = 0.0)
        val strict = config.copy(walkTimeWeight = 3.0)

        // 权重 0：1980 + 0 + 0 + 90 = 2070
        assertEquals(2070.0, Scorer.equivalentSeconds(route, lenient), 0.001)
        assertTrue(
            Scorer.equivalentSeconds(route, strict) > Scorer.equivalentSeconds(route, config),
        )
        // 步行 980s，权重 1.5→3.0 多罚 980×1.5 = 1470
        assertEquals(
            1470.0,
            Scorer.equivalentSeconds(route, strict) -
                Scorer.equivalentSeconds(route, config),
            0.001,
        )
    }

    @Test
    fun `票价权重影响排序`() {
        val cheap = threeLegRoute(firstWalkM = 1000, firstWalkS = 900, fare = 1.0)
        val pricey = threeLegRoute(firstWalkM = 1000, firstWalkS = 900, fare = 20.0)
        // 时长完全相同，只差票价
        assertEquals(cheap.durationS, pricey.durationS)
        assertTrue(
            Scorer.equivalentSeconds(cheap, config) <
                Scorer.equivalentSeconds(pricey, config),
        )
        assertEquals(
            19.0 * 18.0,
            Scorer.equivalentSeconds(pricey, config) -
                Scorer.equivalentSeconds(cheap, config),
            0.001,
        )
    }

    // ---------- 去重 ----------

    @Test
    fun `同一方案去重键相同`() {
        val a = threeLegRoute(firstWalkM = 1000, firstWalkS = 900, lineId = "X")
        val b = threeLegRoute(firstWalkM = 1000, firstWalkS = 900, lineId = "X")
        assertEquals(Scorer.dedupeKey(a), Scorer.dedupeKey(b))
    }

    @Test
    fun `不同线路的去重键不同`() {
        val a = threeLegRoute(firstWalkM = 1000, firstWalkS = 900, lineId = "A")
        val b = threeLegRoute(firstWalkM = 1000, firstWalkS = 900, lineId = "B")
        assertTrue(Scorer.dedupeKey(a) != Scorer.dedupeKey(b))
    }

    @Test
    fun `步行段与骑行段去重键不同`() {
        // 同一条基线，首段分别是步行和骑行 → 必须是两个方案，不能被去重吃掉
        val walk = threeLegRoute(firstWalkM = 1000, firstWalkS = 900, lineId = "X")
        val ride = Route.from(
            legs = listOf(
                rideOnlyLeg(),
                walkLeg(100, 80, SH_ORIGIN.location, SH_DEST.location),
                transitLeg(lineId = "X", durationS = 1000),
            ),
            durationS = 1080,
            distanceM = 6600,
            fareYuan = 5.0,
            nightFlag = false,
        )
        assertTrue(
            "步行版与骑行版键必须不同",
            Scorer.dedupeKey(walk) != Scorer.dedupeKey(ride),
        )
    }

    @Test
    fun `50米以内的距离差异会被分桶吃掉`() {
        // 距离按 50m 分桶，同类型同距离档的两段视为重复
        val a = threeLegRoute(firstWalkM = 1000, firstWalkS = 900, lineId = "X")
        val b = threeLegRoute(firstWalkM = 1040, firstWalkS = 900, lineId = "X")
        // 1000/50 = 20，1040/50 = 20 → 同桶
        assertEquals(Scorer.dedupeKey(a), Scorer.dedupeKey(b))

        val c = threeLegRoute(firstWalkM = 1200, firstWalkS = 900, lineId = "X")
        // 1200/50 = 24 → 不同桶
        assertTrue(Scorer.dedupeKey(a) != Scorer.dedupeKey(c))
    }

    @Test
    fun `换乘段的键带上上下车站`() {
        fun routeWith(fromId: String, toId: String) = Route.from(
            legs = listOf(
                walkLeg(1000, 900, SH_ORIGIN.location, SH_DEST.location),
                transitLeg(lineId = "X").copy(
                    from = Stop(fromId, "上车站", STATION_A),
                    to = Stop(toId, "下车站", STATION_B),
                ),
                walkLeg(100, 80, STATION_B, SH_DEST.location),
            ),
            durationS = 1980,
            distanceM = 6100,
            fareYuan = 5.0,
            nightFlag = false,
        )

        val same = routeWith("S1", "S2")
        val sameAgain = routeWith("S1", "S2")
        val differentStop = routeWith("S1", "S9")
        val differentLine = routeWith("S1", "S2").let {
            // 换线路
            it.copy(legs = it.legs.map { leg ->
                if (leg is TransitLeg) leg.copy(lineId = "Y") else leg
            })
        }

        assertEquals(Scorer.dedupeKey(same), Scorer.dedupeKey(sameAgain))
        assertTrue("下车站不同必须换键", Scorer.dedupeKey(same) != Scorer.dedupeKey(differentStop))
        assertTrue("线路不同必须换键", Scorer.dedupeKey(same) != Scorer.dedupeKey(differentLine))
    }

    // ---------- 标签 ----------

    private fun scored(
        durationS: Int,
        walkM: Int,
        transfers: Int,
        fare: Double,
        hasRide: Boolean = false,
    ): ScoredRoute {
        val legs = buildList {
            if (hasRide) add(rideOnlyLeg())
            else add(walkLeg(walkM, 100, SH_ORIGIN.location, SH_DEST.location))
            repeat(transfers + 1) { add(transitLeg(lineId = "L$it")) }
        }
        val route = Route.from(
            legs = legs,
            durationS = durationS,
            distanceM = 10000,
            fareYuan = fare,
            nightFlag = false,
        )
        return ScoredRoute(route, Scorer.equivalentSeconds(route, config))
    }

    @Test
    fun `各维度最优都拿到标签`() {
        val routes = listOf(
            // 最快、1 次换乘、5 元
            scored(durationS = 1000, walkM = 500, transfers = 1, fare = 5.0),
            // 最少步行、0 换乘、最便宜
            scored(durationS = 2000, walkM = 0, transfers = 0, fare = 1.0),
            // 3 次换乘、最贵、有骑行
            scored(durationS = 3000, walkM = 900, transfers = 3, fare = 9.0, hasRide = true),
        )
        val tagged = Scorer.assignTags(routes)

        assertTrue(PlanTag.FASTEST in tagged[0].tags)
        assertTrue(PlanTag.LEAST_WALK in tagged[1].tags)
        assertTrue(PlanTag.CHEAPEST in tagged[1].tags)
        assertTrue(PlanTag.FEWEST_TRANSFER in tagged[1].tags)
        assertTrue(PlanTag.FEWEST_TRANSFER !in tagged[0].tags)
        assertTrue(PlanTag.FASTEST !in tagged[2].tags)
    }

    @Test
    fun `并列最优的方案都打上标签`() {
        val routes = listOf(
            scored(durationS = 1000, walkM = 500, transfers = 1, fare = 5.0),
            scored(durationS = 1000, walkM = 500, transfers = 1, fare = 5.0),
        )
        Scorer.assignTags(routes).forEach {
            assertTrue("并列最快都应标 FASTEST", PlanTag.FASTEST in it.tags)
            assertTrue("并列最便宜都应标 CHEAPEST", PlanTag.CHEAPEST in it.tags)
        }
    }

    @Test
    fun `空列表不打标签`() {
        assertTrue(Scorer.assignTags(emptyList()).isEmpty())
    }

    @Test
    fun `推荐标签只给首条`() {
        // assignTags 的契约是「输入已按等效时间升序」，routes[0] 即最优解
        val routes = listOf(
            scored(durationS = 3000, walkM = 900, transfers = 3, fare = 9.0),
            scored(durationS = 1000, walkM = 500, transfers = 1, fare = 5.0),
            scored(durationS = 2000, walkM = 0, transfers = 0, fare = 1.0),
        )
        val tagged = Scorer.assignTags(routes)
        assertTrue(PlanTag.RECOMMENDED in tagged[0].tags)
        assertTrue(PlanTag.RECOMMENDED !in tagged[1].tags)
        assertTrue(PlanTag.RECOMMENDED !in tagged[2].tags)
    }

    @Test
    fun `首条必有标签其余维度全不占优的可以没有`() {
        // 四个维度的最优全被首条占掉，后两条拿不到任何维度标签 —— 这是正常的：
        // 列表页只有最优的几张卡带角标，其余是普通备选
        val routes = listOf(
            scored(durationS = 1000, walkM = 500, transfers = 1, fare = 5.0),
            scored(durationS = 5000, walkM = 900, transfers = 5, fare = 9.0),
            scored(durationS = 9000, walkM = 999, transfers = 9, fare = 99.0),
        )
        val tagged = Scorer.assignTags(routes)

        assertTrue("首条必须有标签", tagged[0].tags.isNotEmpty())
        assertTrue(PlanTag.RECOMMENDED in tagged[0].tags)
        assertEquals(
            setOf(
                PlanTag.RECOMMENDED, PlanTag.FASTEST,
                PlanTag.LEAST_WALK, PlanTag.FEWEST_TRANSFER, PlanTag.CHEAPEST,
            ),
            tagged[0].tags,
        )
        assertTrue("后两条可以没有标签", tagged[1].tags.isEmpty())
        assertTrue("后两条可以没有标签", tagged[2].tags.isEmpty())
    }

    @Test
    fun `首条同时拿到推荐与它自身维度的最优`() {
        val routes = listOf(
            scored(durationS = 1000, walkM = 500, transfers = 1, fare = 5.0),
            scored(durationS = 2000, walkM = 0, transfers = 0, fare = 1.0),
        )
        val tagged = Scorer.assignTags(routes)
        assertTrue(PlanTag.RECOMMENDED in tagged[0].tags)
        assertTrue(PlanTag.FASTEST in tagged[0].tags)
        assertTrue(PlanTag.RECOMMENDED !in tagged[1].tags)
    }

    @Test
    fun `标签不改变原有顺序与评分`() {
        val routes = listOf(
            scored(durationS = 3000, walkM = 900, transfers = 3, fare = 9.0),
            scored(durationS = 1000, walkM = 500, transfers = 1, fare = 5.0),
            scored(durationS = 2000, walkM = 0, transfers = 0, fare = 1.0),
        )
        val beforeScores = routes.map { it.equivalentSeconds }
        val tagged = Scorer.assignTags(routes)

        assertEquals(routes.map { it.route.durationS }, tagged.map { it.route.durationS })
        assertEquals(beforeScores, tagged.map { it.equivalentSeconds })
    }

    @Test
    fun `直达方案打直达标签`() {
        val direct = scored(durationS = 2000, walkM = 300, transfers = 0, fare = 5.0)
        val transfer = scored(durationS = 1800, walkM = 300, transfers = 1, fare = 5.0)
        val tagged = Scorer.assignTags(listOf(direct, transfer))

        assertTrue("0 换乘应标直达", PlanTag.DIRECT in tagged[0].tags)
        assertTrue("1 换乘不该标直达", PlanTag.DIRECT !in tagged[1].tags)
    }

    @Test
    fun `含打车的方案标含打车且不算直达`() {
        val taxiRoute = Route.from(
            legs = listOf(
                walkLeg(500, 400, SH_ORIGIN.location, SH_DEST.location),
                transitLeg(durationS = 600),
                walkLeg(100, 80, SH_DEST.location, SH_DEST.location),
                taxiLeg(),
            ),
            durationS = 2000,
            distanceM = 8000,
            fareYuan = 21.0,
            nightFlag = false,
        )
        val tagged = Scorer.assignTags(
            listOf(ScoredRoute(taxiRoute, Scorer.equivalentSeconds(taxiRoute, config)))
        ).single()

        assertTrue("应标含打车", PlanTag.HAS_TAXI in tagged.tags)
        assertTrue("含打车不能标直达", PlanTag.DIRECT !in tagged.tags)
    }

    @Test
    fun `纯步行方案不标直达`() {
        // 没有任何乘车段，transfers 也是 0，但不是「直达」
        val walkOnly = Route.from(
            legs = listOf(walkLeg(2000, 1600, SH_ORIGIN.location, SH_DEST.location)),
            durationS = 1600,
            distanceM = 2000,
            fareYuan = 0.0,
            nightFlag = false,
        )
        val tagged = Scorer.assignTags(
            listOf(ScoredRoute(walkOnly, Scorer.equivalentSeconds(walkOnly, config)))
        )
        assertTrue(PlanTag.DIRECT !in tagged.single().tags)
    }

    // ---------- 辅助 ----------

    /** 骑行段（同一条路径，只把 kind 换成 RIDE）。 */
    private fun rideOnlyLeg() = walkLeg(1500, 400, SH_ORIGIN.location, SH_DEST.location)
        .copy(kind = LegKind.RIDE)

    private companion object {
        val STATION_A = LatLng(121.4700, 31.2300)
        val STATION_B = LatLng(121.3200, 31.1940)
    }
}
