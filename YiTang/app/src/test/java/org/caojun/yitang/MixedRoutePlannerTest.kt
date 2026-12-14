package org.caojun.yitang

import org.caojun.yitang.domain.AmapErrorKind
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.LatLng
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.MixedRoutePlanner
import org.caojun.yitang.domain.PathLeg
import org.caojun.yitang.domain.PlanTag
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.PlannerConfig
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.TransitLeg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 混合方案生成。阈值全部来自 README 第六节实测：
 * - 步行 <800m 不换骑行（500m 直线骑行要绕 2209m）
 * - 骑行时长按 15 km/h 复核取大值
 * - 取还车缓冲 180s
 */
class MixedRoutePlannerTest {

    private fun plan(
        source: FakeRouteDataSource,
        config: PlannerConfig = PlannerConfig(),
        origin: Place = SH_ORIGIN,
        dest: Place = SH_DEST,
    ): AmapResult<org.caojun.yitang.domain.PlanResult> =
        MixedRoutePlanner(source, config).plan(origin, dest)

    private fun ok(r: AmapResult<org.caojun.yitang.domain.PlanResult>) =
        (r as AmapResult.Ok).value

    // ---------- 真实基线 ----------

    @Test
    fun `真实公交基线能生成骑行接驳变体`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to realBaseline()),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))

        assertEquals(5, result.baseCount)
        assertTrue("应生成骑行变体", result.substitutionCount >= 1)
        assertTrue("应发出骑行请求", result.rideCallCount >= 1)
        assertTrue("方案数应多于基线", result.routes.size >= 5)

        // 全部方案的分段都要完整
        result.routes.forEach { sr ->
            assertTrue(sr.route.legs.isNotEmpty())
            assertTrue(sr.equivalentSeconds > 0)
        }
        // 至少有一条含骑行段
        assertTrue(
            "至少一条方案带骑行接驳",
            result.routes.any { sr -> sr.route.legs.any { it.kind == LegKind.RIDE } },
        )
    }

    @Test
    fun `真实基线的变体不产生重复方案`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to realBaseline()),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))
        val keys = result.routes.map { org.caojun.yitang.domain.Scorer.dedupeKey(it.route) }
        assertEquals("去重键不应重复", keys.size, keys.toSet().size)
    }

    @Test
    fun `方案按时长升序`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to realBaseline()),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))

        val durations = result.routes.map { it.route.durationS }
        assertEquals("默认按时长升序", durations, durations.sorted())
    }

    @Test
    fun `真实基线结果都打了标签`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to realBaseline()),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))
        assertTrue(
            "FASTEST 至少标一条",
            result.routes.any { org.caojun.yitang.domain.PlanTag.FASTEST in it.tags },
        )
        assertTrue(
            "CHEAPEST 至少标一条",
            result.routes.any { org.caojun.yitang.domain.PlanTag.CHEAPEST in it.tags },
        )
    }

    // ---------- 替换阈值 ----------

    @Test
    fun `首段步行不足800米时一个骑行请求都不发`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 500, firstWalkS = 400))),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))

        assertEquals("不该发骑行请求", 0, source.rideCallKeys.size)
        assertEquals(0, result.rideCallCount)
        assertEquals(0, result.substitutionCount)
        // 三个边组合（START / END / START+END）都因阈值失败
        assertEquals(3, result.skippedCount)
        assertEquals("只剩原方案", 1, result.routes.size)
    }

    @Test
    fun `末段步行不足800米时不替换末段`() {
        // 首段够长、末段只有 100m
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 1000, firstWalkS = 900))),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))

        // 只有首段发了请求（START 与 START+END 复用同一 key，缓存命中）
        assertEquals(1, source.rideCallKeys.size)
        assertEquals(1, result.rideCallCount)
        assertEquals("只有 START 变体成功", 1, result.substitutionCount)
        assertEquals("END 与 START+END 失败", 2, result.skippedCount)

        val rideVariant = result.routes.first {
            it.route.legs.any { leg -> leg.kind == LegKind.RIDE }
        }
        // 首段被换成骑行，末段仍是步行
        assertEquals(LegKind.RIDE, rideVariant.route.legs.first().kind)
        assertEquals(LegKind.WALK, rideVariant.route.legs.last().kind)
        assertEquals(100, rideVariant.route.legs.last().distanceM)
    }

    @Test
    fun `骑行比步行慢时不替换`() {
        // 步行 1000m/900s；骑行 4800m 按 15km/h = 1152s → 1152+180 > 900，不划算
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 1000, firstWalkS = 900))),
            defaultRide = rideRoute(4800, 900),
        )
        val result = ok(plan(source))

        // 阈值过了所以发了请求，但被 isWorthRide 拒绝
        assertEquals(1, source.rideCallKeys.size)
        assertEquals(0, result.substitutionCount)
        assertEquals("三个边组合全失败", 3, result.skippedCount)
        assertEquals(1, result.routes.size)
    }

    @Test
    fun `骑行超过5公里上限时不替换`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 1000, firstWalkS = 900))),
            defaultRide = rideRoute(6000, 400),
        )
        val result = ok(plan(source))

        assertEquals(1, source.rideCallKeys.size)
        assertEquals(0, result.substitutionCount)
        assertEquals(1, result.routes.size)
    }

    @Test
    fun `替换后总时长按公式重算`() {
        // threeLegRoute 默认 lastWalkS=80、transitS=1000
        // 基线 900+1000+80 = 1980s；换掉 900s 步行 → 1980-900+360+180 = 1620
        // 骑行 1500m 按 15km/h = 360s
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 1000, firstWalkS = 900))),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))

        val base = result.routes.first { it.route.legs.none { l -> l.kind == LegKind.RIDE } }
        assertEquals(1980, base.route.durationS)

        val variant = result.routes.first { it.route.legs.any { l -> l.kind == LegKind.RIDE } }
        assertEquals(1620, variant.route.durationS)
        // 距离：1000+5000+100=6100，换掉 1000m 步行 → 6100-1000+1500=6600
        assertEquals(6600, variant.route.distanceM)
        // 票价不变（骑行不额外花钱）
        assertEquals(base.route.fareYuan, variant.route.fareYuan, 0.001)
        // 步行距离减少，骑行距离增加
        assertEquals(100, variant.route.walkDistanceM)
        assertEquals(1500, variant.route.rideDistanceM)
    }

    @Test
    fun `骑行时长按较大值取用`() {
        // API 说 1500m 只要 60s（≈90km/h，明显不对），按 15km/h 算要 360s → 取 360
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 1000, firstWalkS = 900))),
            defaultRide = rideRoute(1500, 60),
        )
        val result = ok(plan(source))
        val variant = result.routes.firstOrNull {
            it.route.legs.any { l -> l.kind == LegKind.RIDE }
        }
        assertNotNull("应生成变体", variant)
        val rideLeg = variant!!.route.legs.first { it.kind == LegKind.RIDE }
        assertEquals(360, rideLeg.durationS)
    }

    // ---------- strategy=6 插入 ----------

    @Test
    fun `纯地铁核心在两端插入骑行`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(6 to listOf(metroCoreRoute(transitS = 1000))),
            defaultRide = rideRoute(1500, 400),
        )
        val withPoi = SH_ORIGIN.copy(poiId = "BV10024678")
        val destPoi = SH_DEST.copy(poiId = "BV10039905")
        val result = ok(plan(source, origin = withPoi, dest = destPoi))

        // plan() 总是先请求 strategy=0，再请求最少换乘 2（无 poiId 时跳过 6）
        assertEquals(listOf(0, 2, 6), source.transitCalls)
        // strategy=0/2 返回空、strategy=6 返回 1 条，只有 6 有基线
        assertEquals("基线只来自 strategy=6", 1, result.baseCount)

        // 4 条方案：1 原样 + 3 变体（START / END / START+END）
        assertEquals(4, result.routes.size)
        assertEquals(3, result.substitutionCount)
        // 两个不同端点，各发一次（START+END 复用缓存）
        assertEquals(2, source.rideCallKeys.size)

        val both = result.routes.first { r ->
            r.route.legs.count { it.kind == LegKind.RIDE } == 2
        }.route
        assertEquals(3, both.legs.size)
        assertEquals(LegKind.RIDE, both.legs[0].kind)
        assertEquals(LegKind.TRANSIT, both.legs[1].kind)
        assertEquals(LegKind.RIDE, both.legs[2].kind)
        // 时长 = 1000 + 360+180 + 360+180 = 2080（1500m 按 15km/h = 360s）
        assertEquals(2080, both.durationS)
    }

    @Test
    fun `纯地铁核心两端太近时不发请求`() {
        // 出入口贴着起终点 → 直线距离 <800m，插入没意义
        val source = FakeRouteDataSource(
            byStrategy = mapOf(6 to listOf(metroCoreRoute(
                entrance = SH_ORIGIN.location,
                exit = SH_DEST.location,
            ))),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(
            plan(
                source,
                origin = SH_ORIGIN.copy(poiId = "A"),
                dest = SH_DEST.copy(poiId = "B"),
            )
        )

        assertEquals("不该发骑行请求", 0, source.rideCallKeys.size)
        assertEquals(0, result.substitutionCount)
        assertEquals("只剩纯地铁原方案", 1, result.routes.size)
    }

    @Test
    fun `没有poiId时不请求地铁图模式`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 1000, firstWalkS = 900))),
            defaultRide = rideRoute(1500, 400),
        )
        plan(source)  // SH_ORIGIN / SH_DEST 都没 poiId
        assertEquals("只该请求 strategy=0 和 2", listOf(0, 2), source.transitCalls)
    }

    // ---------- 站点枚举（无直达时） ----------

    @Test
    fun `没有直达时枚举站点生成骑行加直达`() {
        // 起点东侧约 1.1km 的站
        val station = metroStation("S1", "某地铁站", LatLng(121.4857, 31.2304))
        // 从该站到终点是直达（0 换乘）
        val directFromStation = metroCoreRoute(
            transitS = 1500,
            entrance = LatLng(121.4857, 31.2304),
            exit = SH_DEST.location,
        )
        // 基线只有换乘方案
        val transferOnly = transferRoute(firstWalkM = 900, firstWalkS = 800)

        val source = FakeRouteDataSource(
            defaultRide = rideRoute(1500, 400),
            stations = listOf(station),
            transitOverride = { origin, _, strategy ->
                when {
                    origin.name == station.name ->
                        if (strategy == 2) AmapResult.ok(listOf(directFromStation))
                        else AmapResult.ok(emptyList())
                    else ->
                        if (strategy == 0) AmapResult.ok(listOf(transferOnly))
                        else AmapResult.ok(emptyList())
                }
            },
        )

        val result = ok(plan(source))

        assertTrue("应查过周边地铁站", source.stationCalls >= 1)
        val mixed = result.routes.firstOrNull { sr ->
            sr.route.transfers == 0 && sr.route.legs.any { it.kind == LegKind.RIDE }
        }
        assertTrue("应产出「骑行 + 直达地铁」方案", mixed != null)

        val route = mixed!!.route
        assertEquals("骑行段应在最前", LegKind.RIDE, route.legs.first().kind)
        assertEquals("后面应是乘车段", LegKind.TRANSIT, route.legs[1].kind)
        assertTrue("应打直达标签", PlanTag.DIRECT in mixed.tags)
        assertTrue(
            "骑行终点应是站点位置，实际 ${source.rideCallKeys}",
            source.rideCallKeys.any { it.endsWith(station.location.toAmap()) },
        )
    }

    @Test
    fun `已有直达基线时不再枚举站点`() {
        val station = metroStation("S1", "某地铁站", LatLng(121.4857, 31.2304))
        val source = FakeRouteDataSource(
            // threeLegRoute 是 0 换乘
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 900, firstWalkS = 800))),
            defaultRide = rideRoute(1500, 400),
            stations = listOf(station),
        )

        val result = ok(plan(source))
        assertEquals("有直达就不该查周边站", 0, source.stationCalls)
        // 只请求 0 和 2，没有额外站点算路
        assertEquals(listOf(0, 2), source.transitCalls)
        assertTrue(result.routes.isNotEmpty())
    }

    @Test
    fun `枚举不到直达时退化为给换乘基线做骑行替换`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(
                transferRoute(firstWalkM = 1000, firstWalkS = 900)
            )),
            defaultRide = rideRoute(1500, 400),
            stations = emptyList(), // 周边没有地铁站
        )
        val result = ok(plan(source))

        assertEquals("起终点两侧各查一次周边站", 2, source.stationCalls)
        // 退化路径：换乘基线照样做首末替换
        assertTrue("应有骑行变体", result.substitutionCount >= 1)
        assertTrue(
            "应存在带骑行的方案",
            result.routes.any { sr -> sr.route.legs.any { it.kind == LegKind.RIDE } },
        )
    }

    @Test
    fun `直达慢太多时不强推直达`() {
        // 直达 6000s，换乘 1600s，差距远超 directToleranceS=1200
        val slowDirect = metroCoreRoute(transitS = 6000)
        val fastTransfer = Route.from(
            legs = listOf(
                walkLeg(200, 160, SH_ORIGIN.location, SH_DEST.location),
                transitLeg(lineId = "A", durationS = 700),
                transitLeg(lineId = "B", durationS = 700),
            ),
            durationS = 1600,
            distanceM = 12000,
            fareYuan = 5.0,
            nightFlag = false,
        )
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(slowDirect, fastTransfer)),
            defaultRide = rideRoute(1500, 400),
        )

        val result = ok(plan(source, config = PlannerConfig(preferDirect = true)))
        assertEquals("换乘方案更快，应排第一", 1, result.routes.first().route.transfers)
    }

    @Test
    fun `直达只慢一点时仍优先直达`() {
        // 直达 2600s（等效 2726），换乘 1560s（等效 2490），差距 236 < 1200 容差
        val direct = metroCoreRoute(transitS = 2600)
        val transfer = Route.from(
            legs = listOf(
                walkLeg(200, 160, SH_ORIGIN.location, SH_DEST.location),
                transitLeg(lineId = "A", durationS = 700),
                transitLeg(lineId = "B", durationS = 700),
            ),
            durationS = 1560,
            distanceM = 12000,
            fareYuan = 5.0,
            nightFlag = false,
        )
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(direct, transfer)),
            defaultRide = rideRoute(1500, 400),
        )

        val result = ok(plan(source, config = PlannerConfig(preferDirect = true)))
        assertEquals(
            "差距在容差内应优先直达（0 换乘）",
            0,
            result.routes.first().route.transfers,
        )
    }

    // ---------- 打车段替换 ----------

    @Test
    fun `末端打车段会被替换成骑行并扣掉车费`() {
        // 高德实测形态：步行603m → 地铁 → 步行117m → 打车840s/15元
        val base = taxiTailRoute()
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(base)),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))

        val variant = result.routes.firstOrNull { sr ->
            sr.route.legs.none { it is org.caojun.yitang.domain.TaxiLeg } &&
                sr.route.legs.any { it.kind == LegKind.RIDE }
        }
        assertNotNull("应把打车段换成骑行", variant)

        val route = variant!!.route
        assertEquals("末段应为骑行", LegKind.RIDE, route.legs.last().kind)
        // 打车前面那段「走到打车点」的步行应一并去掉
        assertEquals("不应残留站内步行", 3, route.legs.size)
        assertEquals(LegKind.TRANSIT, route.legs[1].kind)
        // 票价扣掉 15 元打车费：21 - 15 = 6
        assertEquals(6.0, route.fareYuan, 0.001)
        // 3266 - 840(打车) - 94(站内步行) + 360(1500m 按 15km/h) + 180
        assertEquals(2872, route.durationS)
        // 换成骑行后没有打车段，可以标直达
        assertTrue("应标直达", PlanTag.DIRECT in variant.tags)
    }

    @Test
    fun `打车段无条件替换成骑行`() {
        // 打车只要 120s/2 元，骑行 1500m 约 360s —— 即使更慢也要换
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(
                taxiTailRoute(taxiDurationS = 120, taxiFare = 2.0)
            )),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(
            plan(source, config = PlannerConfig(excludeTaxiRoutes = false))
        )

        val replaced = result.routes.firstOrNull { sr ->
            sr.route.legs.none { it is org.caojun.yitang.domain.TaxiLeg } &&
                sr.route.legs.any { it.kind == LegKind.RIDE }
        }
        assertTrue(
            "即使打车更划算，也应生成骑行替换方案",
            replaced != null,
        )
    }

    @Test
    fun `默认剔除仍含打车的方案`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(taxiTailRoute())),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))

        assertTrue(
            "默认不应出现含打车的方案",
            result.routes.none { sr ->
                sr.route.legs.any { it is org.caojun.yitang.domain.TaxiLeg }
            },
        )
        // 但打车段应该已经变成骑行
        assertTrue(
            "打车段应被替换成骑行",
            result.routes.any { sr ->
                sr.route.legs.any { it.kind == LegKind.RIDE }
            },
        )
    }

    @Test
    fun `关闭打车剔除时保留打车段`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(taxiTailRoute())),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(
            plan(
                source,
                config = PlannerConfig(
                    excludeTaxiRoutes = false,
                    replaceTaxiWithRide = false,
                ),
            )
        )

        assertTrue(
            "关闭剔除后应能看到含打车的方案",
            result.routes.any { sr ->
                sr.route.legs.any { it is org.caojun.yitang.domain.TaxiLeg }
            },
        )
    }

    // ---------- 枚举拼接：丢掉被替代的站内步行 ----------

    @Test
    fun `终点侧拼接后不残留站内步行`() {
        // 终点附近约 1.1km 的站，落在 600~2500m 枚举区间内
        val station = metroStation("D1", "终点附近站", LatLng(121.3300, 31.2000))
        // 公交方案形态：步行(起点→上车) + 地铁 + 步行(下车→站中心)
        val destSide = Route.from(
            legs = listOf(
                walkLeg(500, 400, SH_ORIGIN.location, SH_DEST.location),
                transitLeg(lineId = "A", durationS = 600),
                walkLeg(120, 96, SH_DEST.location, SH_DEST.location),
            ),
            durationS = 1096,
            distanceM = 3620,
            fareYuan = 5.0,
            nightFlag = false,
        )
        val source = FakeRouteDataSource(
            defaultRide = rideRoute(1500, 400),
            stations = listOf(station),
            transitOverride = { origin, destination, strategy ->
                when {
                    destination.name == station.name -> AmapResult.ok(listOf(destSide))
                    origin.name == station.name -> AmapResult.ok(emptyList())
                    strategy == 0 -> AmapResult.ok(listOf(transferRoute()))
                    else -> AmapResult.ok(emptyList())
                }
            },
        )

        val result = ok(plan(source))
        val appended = result.routes.firstOrNull { sr ->
            sr.route.legs.map { it.kind } == listOf(LegKind.WALK, LegKind.TRANSIT, LegKind.RIDE)
        }
        assertNotNull("应生成「步行 + 地铁 + 骑行」", appended)
        // 末段站内步行 96s/120m 应被扣掉
        assertEquals(1096 - 96 + 360 + 180, appended!!.route.durationS)
        assertEquals(500, appended.route.walkDistanceM)
    }

    @Test
    fun `起点侧拼接后不残留站内步行`() {
        val station = metroStation("O1", "起点附近站", LatLng(121.4857, 31.2304))
        // 公交方案形态：步行(站中心→站台) + 地铁
        val originSide = Route.from(
            legs = listOf(
                walkLeg(80, 64, station.location, SH_DEST.location),
                transitLeg(lineId = "B", durationS = 700),
            ),
            durationS = 764,
            distanceM = 3080,
            fareYuan = 4.0,
            nightFlag = false,
        )
        val source = FakeRouteDataSource(
            defaultRide = rideRoute(1500, 400),
            stations = listOf(station),
            transitOverride = { origin, destination, strategy ->
                when {
                    origin.name == station.name -> AmapResult.ok(listOf(originSide))
                    destination.name == station.name -> AmapResult.ok(emptyList())
                    strategy == 0 -> AmapResult.ok(listOf(transferRoute()))
                    else -> AmapResult.ok(emptyList())
                }
            },
        )

        val result = ok(plan(source))
        val prepended = result.routes.firstOrNull { sr ->
            sr.route.legs.map { it.kind } == listOf(LegKind.RIDE, LegKind.TRANSIT)
        }
        assertNotNull("应生成「骑行 + 地铁」", prepended)
        // 首段站内步行 64s/80m 应被扣掉
        assertEquals(764 - 64 + 360 + 180, prepended!!.route.durationS)
        assertEquals(0, prepended.route.walkDistanceM)
    }

    @Test
    fun `替换末段步行时保留中间换乘步行`() {
        // 换乘方案：步行 + 地铁 + 换乘步行 + 地铁 + 末段长步行
        val baseline = Route.from(
            legs = listOf(
                walkLeg(300, 240, SH_ORIGIN.location, SH_DEST.location),
                transitLeg(lineId = "A", durationS = 500),
                walkLeg(150, 120, SH_DEST.location, SH_DEST.location),
                transitLeg(lineId = "B", durationS = 500),
                walkLeg(1000, 800, SH_DEST.location, SH_DEST.location),
            ),
            durationS = 2160,
            distanceM = 7000,
            fareYuan = 6.0,
            nightFlag = false,
        )
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(baseline)),
            defaultRide = rideRoute(1500, 400),
        )

        val result = ok(plan(source))
        val variant = result.routes.firstOrNull { sr ->
            sr.route.legs.map { it.kind } == listOf(
                LegKind.WALK, LegKind.TRANSIT, LegKind.WALK, LegKind.TRANSIT, LegKind.RIDE
            )
        }
        assertNotNull("末段步行应被替换成骑行", variant)
        assertTrue(
            "中间换乘步行不应被删",
            variant!!.route.legs[2].kind == LegKind.WALK,
        )
        assertEquals(150, variant.route.legs[2].distanceM)
    }

    // ---------- 缓存与配额 ----------

    @Test
    fun `相同起终点的骑行请求只发一次`() {
        // 两条基线的上车口相同 → START 变体命中同一缓存
        val entrance = LatLng(121.475884, 31.231844)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(
                threeLegRoute(firstWalkM = 1000, firstWalkS = 900, entrance = entrance, lineId = "A"),
                threeLegRoute(firstWalkM = 1200, firstWalkS = 950, entrance = entrance, lineId = "B"),
            )),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))

        assertEquals("同一 key 只该发一次请求", 1, source.rideCallKeys.size)
        assertEquals(1, result.rideCallCount)
        assertEquals("两条基线各出一个变体", 2, result.substitutionCount)
    }

    @Test
    fun `骑行请求数受上限约束`() {
        // 两条基线必须用**不同**的上车口，否则骑行 key 相同会命中缓存，
        // 根本走不到配额上限这条分支
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(
                threeLegRoute(
                    firstWalkM = 1000, firstWalkS = 900, lineId = "A",
                    entrance = LatLng(121.475884, 31.231844),
                ),
                threeLegRoute(
                    firstWalkM = 1200, firstWalkS = 950, lineId = "B",
                    entrance = LatLng(121.473813, 31.224892),
                ),
            )),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideCalls = 1)))

        assertEquals("只发 1 次", 1, source.rideCallKeys.size)
        assertEquals(1, result.rideCallCount)
        assertEquals("只有第一条基线拿到变体", 1, result.substitutionCount)
        // skipped = 基线A(END、START+END 末段太短) 2 个 + 基线B(START、END、START+END 全被配额挡) 3 个
        assertEquals(5, result.skippedCount)
    }

    @Test
    fun `骑行接口返回空时不生成变体`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 1000, firstWalkS = 900))),
            defaultRide = null,  // rides 表也空 → 返回空列表
        )
        val result = ok(plan(source))

        assertEquals(1, source.rideCallKeys.size)
        assertEquals(0, result.substitutionCount)
        assertEquals(1, result.routes.size)
    }

    @Test
    fun `骑行接口报错时不生成变体也不崩溃`() {
        val source = object : FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 1000, firstWalkS = 900))),
        ) {
            override fun bicycling(
                origin: LatLng, destination: LatLng, alternatives: Int,
            ): AmapResult<List<org.caojun.yitang.domain.Route>> =
                AmapResult.err("DAILY_QUERY_OVER_LIMIT", "10004")
        }
        val result = ok(plan(source))
        assertEquals(0, result.substitutionCount)
        assertEquals(1, result.routes.size)
    }

    // ---------- 错误与空结果 ----------

    @Test
    fun `公交算路失败时整体失败`() {
        val source = FakeRouteDataSource()
        source.transitResult = AmapResult.err("INVALID_USER_KEY", "10001")
        val r = plan(source)
        assertTrue(r is AmapResult.Err)
        assertEquals("INVALID_USER_KEY", (r as AmapResult.Err).info)
        assertEquals(AmapErrorKind.KEY, (r as AmapResult.Err).kind)
    }

    @Test
    fun `公交无方案时返回空结果`() {
        val source = FakeRouteDataSource()
        val result = ok(plan(source))
        assertEquals(0, result.baseCount)
        assertEquals(0, result.routes.size)
        assertEquals(0, result.rideCallCount)
    }

    @Test
    fun `基线为空但地铁图有方案时仍能出结果`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(6 to listOf(metroCoreRoute())),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(
            plan(source, origin = SH_ORIGIN.copy(poiId = "A"), dest = SH_DEST.copy(poiId = "B"))
        )
        assertTrue(result.routes.isNotEmpty())
        assertEquals(3, result.substitutionCount)
    }

    // ---------- 工具函数 ----------

    @Test
    fun `骑行时长按15km每小时估算`() {
        // 1500m / (15/3.6) = 360s，与 API 给的 400s 无关
        assertEquals(360, MixedRoutePlanner.estimatedRideSeconds(1500, 400))
        // API 异常慢也不采信（高德常按 8km/h 给）
        assertEquals(360, MixedRoutePlanner.estimatedRideSeconds(1500, 900))
        // API 异常快也不采信
        assertEquals(360, MixedRoutePlanner.estimatedRideSeconds(1500, 60))
        // 距离为 0 时退回 API 值
        assertEquals(240, MixedRoutePlanner.estimatedRideSeconds(0, 240))
        // 1000m → 240s（四舍五入，不能截成 239）
        assertEquals(240, MixedRoutePlanner.estimatedRideSeconds(1000, 0))
    }

    @Test
    fun `直线距离计算合理`() {
        val a = LatLng(121.4737, 31.2304)
        // 同一点
        assertEquals(0.0, MixedRoutePlanner.haversineMeters(a, a), 0.01)
        // 东西向 0.01 度经度 ≈ 953m（纬度 31°）
        val b = LatLng(121.4837, 31.2304)
        val d = MixedRoutePlanner.haversineMeters(a, b)
        assertTrue("实际 ${d}m 应在 900~1000", d in 900.0..1000.0)
        // 与真实 fixture 的首段步行起点→上车口 ≈ 262m
        val entrance = LatLng(121.475884, 31.231844)
        val e = MixedRoutePlanner.haversineMeters(a, entrance)
        assertTrue("实际 ${e}m 应在 200~350", e in 200.0..350.0)
    }

    // ---------- 分段形态 ----------

    @Test
    fun `骑行段落在正确的边位置`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 1000, firstWalkS = 900))),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))
        val variant = result.routes.first {
            it.route.legs.any { l -> l.kind == LegKind.RIDE }
        }.route

        assertEquals(3, variant.legs.size)
        val ride = variant.legs[0]
        assertTrue(ride is PathLeg)
        // 起点是规划起点，终点是上车站名
        assertEquals(SH_ORIGIN.location, ride.from.location)
        assertEquals("上车站", ride.to.name)
        // 中段仍是地铁
        assertTrue(variant.legs[1] is TransitLeg)
        assertEquals("地铁1号线", (variant.legs[1] as TransitLeg).lineName)
    }

    @Test
    fun `骑行终点优先用出入口而非站中心`() {
        val entrance = LatLng(121.475884, 31.231844)
        val stationCenter = LatLng(121.4700, 31.2300)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(
                threeLegRoute(
                    firstWalkM = 1000, firstWalkS = 900,
                    entrance = entrance,
                )
            )),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))
        // 请求的落点应是出入口坐标
        assertTrue(
            "应以出入口为骑行终点，实际 ${source.rideCallKeys}",
            source.rideCallKeys.single().endsWith(entrance.toAmap()),
        )
        // 站中心坐标不该出现
        assertTrue(source.rideCallKeys.none { it.contains(stationCenter.toAmap()) })
    }

    @Test
    fun `出入口缺失时退回站中心`() {
        val stationCenter = LatLng(121.4700, 31.2300)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(
                threeLegRoute(
                    firstWalkM = 1000, firstWalkS = 900,
                    entrance = null,
                )
            )),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))
        assertEquals(1, result.substitutionCount)
        assertTrue(
            "应退回站中心，实际 ${source.rideCallKeys}",
            source.rideCallKeys.single().endsWith(stationCenter.toAmap()),
        )
    }

    @Test
    fun `topK 限制返回条数`() {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to realBaseline()),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source, config = PlannerConfig(topK = 2)))
        assertEquals(2, result.routes.size)
        // baseCount 仍是完整基线数，不受 topK 影响
        assertEquals(5, result.baseCount)
    }
}
