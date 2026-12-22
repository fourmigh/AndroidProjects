package org.caojun.yitang

import kotlinx.coroutines.runBlocking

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
import org.caojun.yitang.domain.TransportMode
import org.caojun.yitang.domain.Vehicle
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

    private suspend fun plan(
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
    fun `真实公交基线能生成骑行接驳变体`() = runBlocking<Unit> {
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
    fun `真实基线的变体不产生重复方案`() = runBlocking<Unit> {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to realBaseline()),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))
        val keys = result.routes.map { org.caojun.yitang.domain.Scorer.dedupeKey(it.route) }
        assertEquals("去重键不应重复", keys.size, keys.toSet().size)
    }

    @Test
    fun `方案按时长升序`() = runBlocking<Unit> {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to realBaseline()),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))

        val durations = result.routes.map { it.route.durationS }
        assertEquals("默认按时长升序", durations, durations.sorted())
    }

    @Test
    fun `真实基线结果都打了标签`() = runBlocking<Unit> {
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
    fun `首段步行不足800米时一个骑行请求都不发`() = runBlocking<Unit> {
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
    fun `末段步行不足800米时不替换末段`() = runBlocking<Unit> {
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
    fun `骑行比步行慢时也直接替换`() = runBlocking<Unit> {
        // 步行 900s，骑行 4800m ≈ 1152s，比步行慢；不再比较，只要达到阈值就替换
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 1000, firstWalkS = 900))),
            defaultRide = rideRoute(4800, 900),
        )
        val result = ok(plan(source))

        assertEquals(1, source.rideCallKeys.size)
        assertEquals(1, result.substitutionCount)
        assertEquals("END 与 START+END 被阈值挡住", 2, result.skippedCount)
        assertEquals(2, result.routes.size)
        assertTrue(
            "慢的骑行方案也应生成",
            result.routes.any { sr -> sr.route.legs.first().kind == LegKind.RIDE },
        )
    }

    @Test
    fun `骑行超过5公里上限时不替换`() = runBlocking<Unit> {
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
    fun `替换后总时长按公式重算`() = runBlocking<Unit> {
        // threeLegRoute 默认 lastWalkS=80、transitS=1000
        // 基线 900+1000+80 = 1980s；换掉 900s 步行 → 1980-900+360 = 1440（无取还车缓冲）
        // 骑行 1500m 按 15km/h = 360s
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 1000, firstWalkS = 900))),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))

        val base = result.routes.first { it.route.legs.none { l -> l.kind == LegKind.RIDE } }
        assertEquals(1980, base.route.durationS)

        val variant = result.routes.first { it.route.legs.any { l -> l.kind == LegKind.RIDE } }
        assertEquals(1440, variant.route.durationS)
        // 距离：1000+5000+100=6100，换掉 1000m 步行 → 6100-1000+1500=6600
        assertEquals(6600, variant.route.distanceM)
        // 票价不变（骑行不额外花钱）
        assertEquals(base.route.fareYuan, variant.route.fareYuan, 0.001)
        // 步行距离减少，骑行距离增加
        assertEquals(100, variant.route.walkDistanceM)
        assertEquals(1500, variant.route.rideDistanceM)
    }

    @Test
    fun `骑行时长按较大值取用`() = runBlocking<Unit> {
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
    fun `纯地铁核心在两端插入骑行`() = runBlocking<Unit> {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(6 to listOf(metroCoreRoute(transitS = 1000))),
            defaultRide = rideRoute(1500, 400),
        )
        val withPoi = SH_ORIGIN.copy(poiId = "BV10024678")
        val destPoi = SH_DEST.copy(poiId = "BV10039905")
        val result = ok(plan(source, origin = withPoi, dest = destPoi))

        // 先请求 strategy=0、2、6，再对纯地铁 0 换乘方案查一次原站票价（strategy=2）
        assertEquals(listOf(0, 2, 6, 2), source.transitCalls)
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
        // 时长 = 1000 + 360 + 360 = 1720（1500m 按 15km/h = 360s，无取还车缓冲）
        assertEquals(1720, both.durationS)
    }

    @Test
    fun `纯地铁核心两端太近时不发请求`() = runBlocking<Unit> {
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
    fun `没有poiId时不请求地铁图模式`() = runBlocking<Unit> {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 1000, firstWalkS = 900))),
            defaultRide = rideRoute(1500, 400),
        )
        plan(source)  // SH_ORIGIN / SH_DEST 都没 poiId
        assertEquals("只该请求 strategy=0、2 及一次原站票价重算", listOf(0, 2, 2), source.transitCalls)
    }

    // ---------- 站点枚举（无直达时） ----------

    @Test
    fun `没有直达时枚举站点生成骑行加直达`() = runBlocking<Unit> {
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
    fun `已有直达基线时不再枚举站点`() = runBlocking<Unit> {
        val station = metroStation("S1", "某地铁站", LatLng(121.4857, 31.2304))
        val source = FakeRouteDataSource(
            // threeLegRoute 是 0 换乘
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 900, firstWalkS = 800))),
            defaultRide = rideRoute(1500, 400),
            stations = listOf(station),
        )

        val result = ok(plan(source))
        assertEquals("有直达就不该查周边站", 0, source.stationCalls)
        // 只请求 0、2 和一次原站票价重算，没有额外站点算路
        assertEquals(listOf(0, 2, 2), source.transitCalls)
        assertTrue(result.routes.isNotEmpty())
    }

    @Test
    fun `枚举不到直达时退化为给换乘基线做骑行替换`() = runBlocking<Unit> {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(
                transferRoute(firstWalkM = 1000, firstWalkS = 900)
            )),
            defaultRide = rideRoute(1500, 400),
            stations = emptyList(), // 周边没有地铁站
        )
        val result = ok(plan(source))

        assertEquals("起终点两侧各查一次周边站", 2, source.stationCalls)
        // 退化路径：换乘基线照样做首末替换（规划过程不变）
        assertTrue("替换统计应记录换乘基线的首末替换", result.substitutionCount >= 1)
        assertTrue("应发出骑行请求", source.rideCallKeys.isNotEmpty())
        assertTrue(
            "本地生成的换乘变体不展示",
            result.routes.none { sr -> sr.route.legs.any { it.kind == LegKind.RIDE } },
        )
    }

    @Test
    fun `直达慢太多时不强推直达`() = runBlocking<Unit> {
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
    fun `直达只慢一点时仍优先直达`() = runBlocking<Unit> {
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
    fun `末端打车段会被替换成骑行并扣掉车费`() = runBlocking<Unit> {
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
        // 3266 - 840(打车) - 94(站内步行) + 360(1500m 按 15km/h) = 2692（无取还车缓冲）
        assertEquals(2692, route.durationS)
        // 换成骑行后没有打车段，可以标直达
        assertTrue("应标直达", PlanTag.DIRECT in variant.tags)
    }

    @Test
    fun `打车段无条件替换成骑行`() = runBlocking<Unit> {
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
    fun `默认剔除仍含打车的方案`() = runBlocking<Unit> {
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
    fun `关闭打车剔除时保留打车段`() = runBlocking<Unit> {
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
    fun `终点侧拼接后不残留站内步行`() = runBlocking<Unit> {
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
        // 末段站内步行 96s/120m 应被扣掉（无取还车缓冲）
        assertEquals(1096 - 96 + 360, appended!!.route.durationS)
        assertEquals(500, appended.route.walkDistanceM)
    }

    @Test
    fun `起点侧拼接后不残留站内步行`() = runBlocking<Unit> {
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
        // 首段站内步行 64s/80m 应被扣掉（无取还车缓冲）
        assertEquals(764 - 64 + 360, prepended!!.route.durationS)
        assertEquals(0, prepended.route.walkDistanceM)
    }

    @Test
    fun `换乘基线做末段替换时保留中间换乘步行且最终不展示换乘变体`() = runBlocking<Unit> {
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
        assertTrue("末段长步行应触发骑行替换", result.substitutionCount >= 1)
        // 本地生成的换乘变体不展示；保留原始基线，且中间换乘步行仍在
        val original = result.routes.firstOrNull { sr ->
            sr.route.legs.map { it.kind } == listOf(
                LegKind.WALK, LegKind.TRANSIT, LegKind.WALK, LegKind.TRANSIT, LegKind.WALK
            )
        }
        assertNotNull("应保留原始换乘基线", original)
        assertEquals("中间换乘步行不应被删", 150, original!!.route.legs[2].distanceM)
        assertTrue(
            "本地生成的换乘变体不展示",
            result.routes.none { sr -> sr.route.legs.any { it.kind == LegKind.RIDE } },
        )
    }

    // ---------- 缓存与配额 ----------

    @Test
    fun `相同起终点的骑行请求只发一次`() = runBlocking<Unit> {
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
    fun `骑行请求数受上限约束`() = runBlocking<Unit> {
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
    fun `骑行接口返回空时不生成变体`() = runBlocking<Unit> {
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
    fun `骑行接口报错时不生成变体也不崩溃`() = runBlocking<Unit> {
        val source = object : FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 1000, firstWalkS = 900))),
        ) {
            override suspend fun bicycling(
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
    fun `公交算路失败时整体失败`() = runBlocking<Unit> {
        val source = FakeRouteDataSource()
        source.transitResult = AmapResult.err("INVALID_USER_KEY", "10001")
        val r = plan(source)
        assertTrue(r is AmapResult.Err)
        assertEquals("INVALID_USER_KEY", (r as AmapResult.Err).info)
        assertEquals(AmapErrorKind.KEY, (r as AmapResult.Err).kind)
    }

    @Test
    fun `公交无方案时返回空结果`() = runBlocking<Unit> {
        val source = FakeRouteDataSource()
        val result = ok(plan(source))
        assertEquals(0, result.baseCount)
        assertEquals(0, result.routes.size)
        assertEquals(0, result.rideCallCount)
    }

    @Test
    fun `基线为空但地铁图有方案时仍能出结果`() = runBlocking<Unit> {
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
    fun `骑行时长按15km每小时估算`() = runBlocking<Unit> {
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
    fun `直线距离计算合理`() = runBlocking<Unit> {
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
    fun `骑行段落在正确的边位置`() = runBlocking<Unit> {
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
    fun `骑行终点优先用出入口而非站中心`() = runBlocking<Unit> {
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
    fun `出入口缺失时退回站中心`() = runBlocking<Unit> {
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
    fun `topK 限制返回条数`() = runBlocking<Unit> {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to realBaseline()),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source, config = PlannerConfig(topK = 2)))
        assertEquals(2, result.routes.size)
        // baseCount 仍是完整基线数，不受 topK 影响
        assertEquals(5, result.baseCount)
    }

    // ---------- 调试开关与方案类型 ----------

    @Test
    fun `关闭步行超过后短步行也换骑行`() = runBlocking<Unit> {
        // 首段步行 300m：低于 800m 阈值，默认不换骑行
        val base = threeLegRoute(firstWalkM = 300, firstWalkS = 240)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(base)),
            defaultRide = rideRoute(1500, 400),
        )
        val defaultResult = ok(plan(source))
        assertTrue(
            "默认阈值下 300m 步行不该换骑行",
            defaultResult.routes.all { sr -> sr.route.legs.none { it.kind == LegKind.RIDE } },
        )

        val source2 = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(base)),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(
            plan(
                source2,
                config = PlannerConfig(minWalkEnabled = false),
            )
        )
        assertTrue(result.substitutionCount >= 1)
        assertTrue(
            "关闭阈值后应产出首段骑行的方案",
            result.routes.any { sr -> sr.route.legs.first().kind == LegKind.RIDE },
        )
    }

    @Test
    fun `关闭骑行最远限制后超长接驳也接受`() = runBlocking<Unit> {
        suspend fun run(config: PlannerConfig): AmapResult<org.caojun.yitang.domain.PlanResult> {
            val source = FakeRouteDataSource(
                byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 900, firstWalkS = 800))),
                defaultRide = rideRoute(8000, 1200), // 超过默认 5km
            )
            return plan(source, config = config)
        }

        val blocked = ok(run(PlannerConfig()))
        assertTrue(
            "默认 5km 上限应挡住 8km 骑行",
            blocked.routes.all { sr -> sr.route.legs.none { it.kind == LegKind.RIDE } },
        )
        val allowed = ok(run(PlannerConfig(maxRideEnabled = false)))
        assertTrue(
            "关闭上限后 8km 骑行应可用",
            allowed.routes.any { sr -> sr.route.legs.any { it.kind == LegKind.RIDE } },
        )
    }

    @Test
    fun `关闭骑行速度开关时使用 API 返回的时长`() = runBlocking<Unit> {
        // API 返回 400s，与 15km/h 估算的 360s 不同，便于区分
        assertEquals(
            400,
            MixedRoutePlanner.estimatedRideSeconds(
                1500, 400, PlannerConfig(rideSpeedEnabled = false)
            ),
        )
        assertEquals(
            360,
            MixedRoutePlanner.estimatedRideSeconds(
                1500, 400, PlannerConfig(rideSpeedEnabled = true)
            ),
        )
    }

    @Test
    fun `超过步行阈值就直接换骑行不再比较快慢`() = runBlocking<Unit> {
        // 骑行 API 时长 1200s 比 900m 步行的 800s 还慢，但仍然直接替换（不再比较值不值）
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(threeLegRoute(firstWalkM = 900, firstWalkS = 800))),
            defaultRide = rideRoute(1500, 1200),
        )
        val result = ok(plan(source, config = PlannerConfig(rideSpeedEnabled = false)))
        val rideRoute = result.routes.firstOrNull { sr ->
            sr.route.legs.first().kind == LegKind.RIDE
        }
        assertNotNull("即使骑行更慢也应生成骑行方案", rideRoute)
        // 没有取还车缓冲：原总时长 800+1000+80=1880，替换首段 800 → 1200 = 2280
        assertEquals(1880 - 800 + 1200, rideRoute!!.route.durationS)
    }

    @Test
    fun `公交模式只请求不乘地铁并产出骑行加公交`() = runBlocking<Unit> {
        val busBase = threeLegRoute(firstWalkM = 900, firstWalkS = 800, vehicle = Vehicle.BUS)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(
                0 to listOf(threeLegRoute(firstWalkM = 900, firstWalkS = 800)),
                5 to listOf(busBase),
            ),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.BUS)))

        assertEquals("公交模式只该请求 strategy=5", listOf(5), source.transitCalls)
        assertEquals("公交模式不做地铁站枚举", 0, source.stationCalls)
        assertTrue(result.routes.any { sr -> sr.route.hasBus })
        assertTrue(
            "应产出骑行 + 公交",
            result.routes.any { sr ->
                sr.route.hasBus && sr.route.legs.any { it.kind == LegKind.RIDE }
            },
        )
        assertTrue(
            "公交模式不应含地铁",
            result.routes.none { sr -> sr.route.hasMetro },
        )
    }

    @Test
    fun `公交模式用真实不乘地铁 fixture 能产出骑行加公交`() = runBlocking<Unit> {
        val source = FakeRouteDataSource(
            byStrategy = mapOf(5 to realBusBaseline()),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.BUS)))

        assertEquals(listOf(5), source.transitCalls)
        assertTrue("应有公交方案", result.routes.any { sr -> sr.route.hasBus })
        assertTrue(
            "真实公交 fixture 应能生成骑行 + 公交",
            result.routes.any { sr ->
                sr.route.hasBus && sr.route.legs.any { it.kind == LegKind.RIDE }
            },
        )
    }

    @Test
    fun `地铁模式过滤纯公交方案`() = runBlocking<Unit> {
        val metro = threeLegRoute(firstWalkM = 900, firstWalkS = 800, lineId = "M1")
        val bus = threeLegRoute(
            firstWalkM = 900, firstWalkS = 800, lineId = "B1", vehicle = Vehicle.BUS
        )
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(metro, bus)),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))

        assertTrue(result.routes.isNotEmpty())
        assertTrue(
            "地铁模式不应出现不含地铁的纯公交方案",
            result.routes.none { sr ->
                val r = sr.route
                !r.hasMetro && r.hasBus
            },
        )
    }

    // ---------- 公交站枚举 ----------

    @Test
    fun `公交模式枚举终点周边公交站拼一条公交加骑行`() = runBlocking<Unit> {
        val stopPos = LatLng(121.3300, 31.1950) // 距终点约 1km
        val busRoute = threeLegRoute(
            firstWalkM = 200,
            firstWalkS = 160,
            lastWalkM = 120,
            lastWalkS = 96,
            vehicle = Vehicle.BUS,
        )
        var enumCalls = 0
        val source = FakeRouteDataSource(
            busStops = listOf(busStop("B1", "某公交站", stopPos)),
            defaultRide = rideRoute(1500, 400),
            transitOverride = { _, dest, strategy ->
                if (strategy == MixedRoutePlanner.STRATEGY_NO_METRO && dest.location == stopPos) {
                    enumCalls++
                    AmapResult.ok(listOf(busRoute))
                } else {
                    AmapResult.ok(emptyList())
                }
            },
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.BUS)))

        assertEquals("两侧各查一次周边公交站", 2, source.busStopCalls)
        assertEquals("终点侧公交站应触发一次算路", 1, enumCalls)
        val mixed = result.routes.firstOrNull { sr ->
            sr.route.hasBus && !sr.route.hasMetro &&
                sr.route.transfers == 0 &&
                sr.route.legs.last().kind == LegKind.RIDE
        }
        assertNotNull("应生成「公交到站 + 骑行到终点」方案", mixed)
        assertTrue(
            "骑行终点应为真实终点，实际 ${source.rideCallKeys}",
            source.rideCallKeys.any { it.endsWith(SH_DEST.location.toAmap()) },
        )
    }

    @Test
    fun `公交站枚举过滤换乘公交`() = runBlocking<Unit> {
        val stopPos = LatLng(121.3300, 31.1950)
        val mid1 = LatLng(121.4700, 31.2300)
        val mid2 = LatLng(121.3200, 31.1940)
        val transferBus = Route.from(
            legs = listOf(
                walkLeg(200, 160, SH_ORIGIN.location, mid1),
                transitLeg(lineId = "A", lineName = "18路", vehicle = Vehicle.BUS, entrance = null, exit = null),
                walkLeg(100, 80, mid1, mid2),
                transitLeg(lineId = "B", lineName = "962路", vehicle = Vehicle.BUS, entrance = null, exit = null),
                walkLeg(120, 96, mid2, SH_DEST.location),
            ),
            durationS = 2400,
            distanceM = 9000,
            fareYuan = 4.0,
            nightFlag = false,
        )
        val source = FakeRouteDataSource(
            busStops = listOf(busStop("B1", "某公交站", stopPos)),
            defaultRide = rideRoute(1500, 400),
            transitOverride = { _, dest, strategy ->
                if (strategy == MixedRoutePlanner.STRATEGY_NO_METRO && dest.location == stopPos) {
                    AmapResult.ok(listOf(transferBus))
                } else {
                    AmapResult.ok(emptyList())
                }
            },
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.BUS)))

        assertTrue(
            "1 换乘公交不应生成公交 + 骑行方案",
            result.routes.none { sr -> sr.route.legs.any { it.kind == LegKind.RIDE } },
        )
    }

    @Test
    fun `公交模式已有直达时仍枚举周边公交站`() = runBlocking<Unit> {
        val stopPos = LatLng(121.3300, 31.1950)
        // 直达公交首末步行都只有 200m，默认阈值下不会换骑行
        val directBus = threeLegRoute(
            firstWalkM = 200,
            firstWalkS = 160,
            lastWalkM = 120,
            lastWalkS = 96,
            vehicle = Vehicle.BUS,
        )
        val source = FakeRouteDataSource(
            busStops = listOf(busStop("B1", "某公交站", stopPos)),
            defaultRide = rideRoute(1500, 400),
            transitOverride = { origin, dest, strategy ->
                if (strategy != MixedRoutePlanner.STRATEGY_NO_METRO) {
                    AmapResult.ok(emptyList())
                } else if (dest.location == stopPos) {
                    AmapResult.ok(listOf(directBus))
                } else if (origin.location == SH_ORIGIN.location &&
                    dest.location == SH_DEST.location
                ) {
                    AmapResult.ok(listOf(directBus))
                } else {
                    AmapResult.ok(emptyList())
                }
            },
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.BUS)))

        assertEquals("两侧各查一次周边公交站", 2, source.busStopCalls)
        assertTrue(
            "即使已有直达，也应枚举出带骑行的公交方案",
            result.routes.any { sr ->
                sr.route.hasBus && sr.route.legs.any { it.kind == LegKind.RIDE }
            },
        )
    }

    @Test
    fun `关闭站点枚举后公交模式不查公交站`() = runBlocking<Unit> {
        val stopPos = LatLng(121.3300, 31.1950)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(5 to listOf(threeLegRoute(firstWalkM = 200, firstWalkS = 160, vehicle = Vehicle.BUS))),
            busStops = listOf(busStop("B1", "某公交站", stopPos)),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(
            plan(
                source,
                config = PlannerConfig(
                    transportMode = TransportMode.BUS,
                    enableStationEnumeration = false,
                ),
            )
        )
        assertEquals(0, source.busStopCalls)
        assertTrue(result.routes.isNotEmpty())
    }

    @Test
    fun `站点枚举范围跟随骑行最远而不是固定 2点5 公里`() = runBlocking<Unit> {
        // 距终点约 3.3km 的公交站：旧逻辑 maxRideToStationM=2500 会直接排除
        val farStopPos = LatLng(121.3199, 31.2244)
        val busRoute = threeLegRoute(firstWalkM = 200, firstWalkS = 160, vehicle = Vehicle.BUS)

        suspend fun run(config: PlannerConfig): Pair<AmapResult<org.caojun.yitang.domain.PlanResult>, FakeRouteDataSource> {
            val source = FakeRouteDataSource(
                busStops = listOf(busStop("B1", "远一点的公交站", farStopPos)),
                defaultRide = rideRoute(1500, 400),
                transitOverride = { _, dest, strategy ->
                    if (strategy == MixedRoutePlanner.STRATEGY_NO_METRO && dest.location == farStopPos) {
                        AmapResult.ok(listOf(busRoute))
                    } else {
                        AmapResult.ok(emptyList())
                    }
                },
            )
            return plan(source, config = config) to source
        }

        // 默认「骑行最远」5km：3.3km 的公交站应纳入枚举
        val (withDefault, source1) = run(PlannerConfig(transportMode = TransportMode.BUS))
        val result1 = ok(withDefault)
        assertEquals(2, source1.busStopCalls)
        assertTrue(
            "默认 5km 内应枚举到 3.3km 的公交站",
            result1.routes.any { sr ->
                sr.route.hasBus && sr.route.legs.any { it.kind == LegKind.RIDE }
            },
        )

        // 骑行最远调到 2km：同一个站应被排除
        val (withShort, source2) = run(
            PlannerConfig(transportMode = TransportMode.BUS, maxRideM = 2000)
        )
        assertEquals(listOf(5), source2.transitCalls)
        assertTrue(ok(withShort).routes.isEmpty())
    }

    // ---------- 换乘公交截断：只坐第一辆公交 + 骑行 ----------

    private fun busTransferRoute(
        firstWalkM: Int,
        firstWalkS: Int,
        firstBusTo: LatLng,
        firstBusVia: List<org.caojun.yitang.domain.Stop> = emptyList(),
    ): Route {
        val mid1 = LatLng(121.4700, 31.2300)
        val mid2 = LatLng(121.3200, 31.1940)
        val firstTransit = transitLeg(
            lineId = "A", lineName = "18路", durationS = 1000,
            from = mid1, to = firstBusTo,
            entrance = null, exit = null, vehicle = Vehicle.BUS,
        ).copy(viaStops = firstBusVia, viaNum = firstBusVia.size)
        return Route.from(
            legs = listOf(
                walkLeg(firstWalkM, firstWalkS, SH_ORIGIN.location, mid1),
                firstTransit,
                walkLeg(100, 80, firstBusTo, mid2),
                transitLeg(
                    lineId = "B", lineName = "962路", durationS = 600,
                    from = mid2, to = SH_DEST.location,
                    entrance = null, exit = null, vehicle = Vehicle.BUS,
                ),
                walkLeg(100, 80, SH_DEST.location, SH_DEST.location),
            ),
            durationS = firstWalkS + 1000 + 80 + 600 + 80,
            distanceM = firstWalkM + 3600 + 100 + 2200 + 100,
            fareYuan = 4.0,
            nightFlag = false,
        )
    }

    @Test
    fun `换乘公交截断成第一辆公交加骑行`() = runBlocking<Unit> {
        val firstBusTo = LatLng(121.3300, 31.1950) // 第一辆公交下车站，距终点约 1km
        val transferBus = busTransferRoute(firstWalkM = 300, firstWalkS = 240, firstBusTo = firstBusTo)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(5 to listOf(transferBus)),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.BUS)))

        val truncated = result.routes.firstOrNull { sr ->
            sr.route.legs.map { it.kind } == listOf(LegKind.WALK, LegKind.TRANSIT, LegKind.RIDE)
        }
        assertNotNull("应生成「第一辆公交 → 骑行」方案", truncated)
        val route = truncated!!.route
        assertEquals("应只剩一段公交", 1, route.legs.count { it is TransitLeg })
        assertEquals("第一辆公交应为 18路", "A", (route.legs[1] as TransitLeg).lineId)
        assertTrue("截断后应为 0 换乘", route.transfers == 0)
        assertTrue("应打直达标签", PlanTag.DIRECT in truncated.tags)
        // 原方案 18路+962路 共 4 元；截断后只剩 18路，按 2 元/段重算
        assertEquals("截断后票价应为 2 元", 2.0, route.fareYuan, 0.001)
        assertTrue(
            "骑行起点应是第一辆公交下车站",
            source.rideCallKeys.any { it.startsWith(firstBusTo.toAmap()) },
        )
        // 原换乘方案仍保留
        val original = result.routes.first { sr ->
            sr.route.legs.count { it is TransitLeg } == 2
        }
        assertEquals("原换乘方案票价仍是 4 元", 4.0, original.route.fareYuan, 0.001)
    }

    @Test
    fun `首辆公交下车站骑行超过最远距离时放弃截断`() = runBlocking<Unit> {
        val firstBusTo = LatLng(121.3300, 31.1950)
        val transferBus = busTransferRoute(firstWalkM = 300, firstWalkS = 240, firstBusTo = firstBusTo)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(5 to listOf(transferBus)),
            defaultRide = rideRoute(1500, 400), // 1500m > maxRideM 1000
        )
        val result = ok(
            plan(source, config = PlannerConfig(transportMode = TransportMode.BUS, maxRideM = 1000))
        )

        assertTrue(
            "骑行超过上限时不应生成截断方案",
            result.routes.none { sr -> sr.route.legs.any { it.kind == LegKind.RIDE } },
        )
        assertTrue(result.routes.any { sr -> sr.route.legs.count { it is TransitLeg } == 2 })
    }

    @Test
    fun `截断后首段步行够长时再生成骑行加公交加骑行`() = runBlocking<Unit> {
        val firstBusTo = LatLng(121.3300, 31.1950)
        val transferBus = busTransferRoute(firstWalkM = 900, firstWalkS = 800, firstBusTo = firstBusTo)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(5 to listOf(transferBus)),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.BUS)))

        val bothRides = result.routes.firstOrNull { sr ->
            sr.route.legs.map { it.kind } == listOf(LegKind.RIDE, LegKind.TRANSIT, LegKind.RIDE)
        }
        assertNotNull("应生成「骑行 → 公交 → 骑行」方案", bothRides)
        assertEquals(1, bothRides!!.route.legs.count { it is TransitLeg })
        assertEquals(0, bothRides.route.transfers)
    }

    @Test
    fun `截断请求先于公交站枚举`() = runBlocking<Unit> {
        val firstBusTo = LatLng(121.3300, 31.1950)
        val stopPos = LatLng(121.3400, 31.2000)
        val transferBus = busTransferRoute(firstWalkM = 300, firstWalkS = 240, firstBusTo = firstBusTo)
        val busDirect = threeLegRoute(firstWalkM = 200, firstWalkS = 160, vehicle = Vehicle.BUS)
        val source = FakeRouteDataSource(
            busStops = listOf(busStop("B1", "某公交站", stopPos)),
            defaultRide = rideRoute(1500, 400),
            transitOverride = { origin, dest, strategy ->
                when {
                    strategy != MixedRoutePlanner.STRATEGY_NO_METRO -> AmapResult.ok(emptyList())
                    dest.location == stopPos -> AmapResult.ok(listOf(busDirect))
                    origin.location == SH_ORIGIN.location &&
                        dest.location == SH_DEST.location -> AmapResult.ok(listOf(transferBus))
                    else -> AmapResult.ok(emptyList())
                }
            },
        )
        ok(plan(source, config = PlannerConfig(transportMode = TransportMode.BUS)))

        assertTrue(source.rideCallKeys.isNotEmpty())
        assertTrue(
            "第一笔骑行请求应来自截断（下车站 ${firstBusTo.toAmap()}），实际 ${source.rideCallKeys}",
            source.rideCallKeys.first().startsWith(firstBusTo.toAmap()),
        )
    }

    @Test
    fun `截断时在第一段公交的中间站里选离终点最近的一站`() = runBlocking<Unit> {
        val nearStop = LatLng(121.3200, 31.2000) // 距终点约 620m
        val otherStop = LatLng(121.3210, 31.2050) // 距终点约 1.2km
        val transferStop = LatLng(121.3300, 31.1950) // 距终点约 1km
        val transferBus = busTransferRoute(
            firstWalkM = 300, firstWalkS = 240, firstBusTo = transferStop,
            firstBusVia = listOf(
                org.caojun.yitang.domain.Stop.of("近站", nearStop),
                org.caojun.yitang.domain.Stop.of("次近站", otherStop),
            ),
        )
        val source = FakeRouteDataSource(
            byStrategy = mapOf(5 to listOf(transferBus)),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.BUS)))

        val truncated = result.routes.firstOrNull { sr ->
            sr.route.legs.map { it.kind } == listOf(LegKind.WALK, LegKind.TRANSIT, LegKind.RIDE)
        }
        assertNotNull("应生成截断方案", truncated)
        val transit = truncated!!.route.legs[1] as TransitLeg
        assertEquals("应在离终点最近的中间站下车", "近站", transit.to.name)
        assertEquals("从起点坐到近站只乘 1 站", 1, transit.stationCount)
        assertTrue(
            "骑行起点应是最近中间站，实际 ${source.rideCallKeys}",
            source.rideCallKeys.any { it.startsWith(nearStop.toAmap()) },
        )
        assertTrue(
            "不该在换乘站下车骑行",
            source.rideCallKeys.none { it.startsWith(transferStop.toAmap()) },
        )
    }

    @Test
    fun `最近站骑行超限时换下一个候选站`() = runBlocking<Unit> {
        val nearStop = LatLng(121.3200, 31.2000) // 最近，但骑行 8km 超上限
        val otherStop = LatLng(121.3210, 31.2050)
        val transferStop = LatLng(121.3300, 31.1950) // 第二近
        val transferBus = busTransferRoute(
            firstWalkM = 300, firstWalkS = 240, firstBusTo = transferStop,
            firstBusVia = listOf(
                org.caojun.yitang.domain.Stop.of("近站", nearStop),
                org.caojun.yitang.domain.Stop.of("次近站", otherStop),
            ),
        )
        val source = FakeRouteDataSource(
            byStrategy = mapOf(5 to listOf(transferBus)),
            rides = mapOf(
                "${nearStop.toAmap()}>${SH_DEST.location.toAmap()}" to rideRoute(8000, 1200),
            ),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.BUS)))

        val truncated = result.routes.firstOrNull { sr ->
            sr.route.legs.map { it.kind } == listOf(LegKind.WALK, LegKind.TRANSIT, LegKind.RIDE)
        }
        assertNotNull("应在下一个候选站生成截断方案", truncated)
        val transit = truncated!!.route.legs[1] as TransitLeg
        assertEquals("最近站超限后应改在原下车站下车", "下车站", transit.to.name)
        assertEquals("从起点坐到原下车站乘 3 站", 3, transit.stationCount)
        assertTrue(
            "先尝试过最近站，实际 ${source.rideCallKeys}",
            source.rideCallKeys.first().startsWith(nearStop.toAmap()),
        )
        assertTrue(
            "再尝试下一个候选站",
            source.rideCallKeys.any { it.startsWith(transferStop.toAmap()) },
        )
    }

    // ---------- 地铁换乘截断：坐到最后一段地铁下车站直接骑行到终点 ----------

    private fun metroTransferBusRoute(
        metroVia: List<org.caojun.yitang.domain.Stop> = emptyList(),
    ): Route {
        val metroFrom = LatLng(121.4700, 31.2300)
        val metroTo = LatLng(121.4350, 31.1850)
        val metroExit = LatLng(121.4345, 31.1845)
        val busFrom = LatLng(121.4300, 31.1900)
        val busTo = LatLng(121.3300, 31.1950) // 距终点约 1km
        val metro = transitLeg(
            lineId = "M4",
            lineName = "地铁4号线",
            durationS = 1800,
            from = metroFrom,
            to = metroTo,
            entrance = metroFrom,
            exit = metroExit,
            vehicle = Vehicle.METRO,
        ).copy(
            to = org.caojun.yitang.domain.Stop.of("上海体育馆", metroTo),
            viaStops = metroVia,
            viaNum = if (metroVia.isEmpty()) 3 else metroVia.size,
        )
        val bus = transitLeg(
            lineId = "B1",
            lineName = "某路公交",
            durationS = 600,
            from = busFrom,
            to = busTo,
            entrance = null,
            exit = null,
            vehicle = Vehicle.BUS,
        )
        return Route.from(
            legs = listOf(
                walkLeg(300, 240, SH_ORIGIN.location, metroFrom),
                metro,
                walkLeg(120, 90, metroExit, busFrom),
                bus,
                walkLeg(100, 80, busTo, SH_DEST.location),
            ),
            durationS = 240 + 1800 + 90 + 600 + 80,
            distanceM = 300 + 8000 + 120 + 3500 + 100,
            fareYuan = 5.0,
            nightFlag = false,
        )
    }

    @Test
    fun `地铁换乘公交截断成地铁下车站直接骑行`() = runBlocking<Unit> {
        val metroTransfer = metroTransferBusRoute()
        // 都查模式：地铁、公交各自独立规划，公交侧有 0 换乘直达，地铁侧仍应生成截断方案
        val busDirect = threeLegRoute(firstWalkM = 200, firstWalkS = 160, vehicle = Vehicle.BUS)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(
                0 to listOf(metroTransfer),
                2 to listOf(metroTransfer),
                5 to listOf(busDirect),
            ),
            defaultRide = rideRoute(13000, 3200),
        )
        val result = ok(
            plan(
                source,
                config = PlannerConfig(
                    transportMode = TransportMode.ALL,
                    maxRideM = 15_000,
                ),
            )
        )

        val truncated = result.routes.firstOrNull { sr ->
            sr.route.hasMetro && !sr.route.hasBus &&
                sr.route.legs.map { it.kind } == listOf(LegKind.WALK, LegKind.TRANSIT, LegKind.RIDE)
        }
        assertNotNull("即使有公交直达，也应生成「地铁 → 骑行」截断方案", truncated)
        val route = truncated!!.route
        assertEquals("应只剩一段地铁", 1, route.legs.count { it is TransitLeg })
        assertEquals(0, route.transfers)
        assertTrue("应打直达标签", PlanTag.DIRECT in truncated.tags)
        val ride = route.legs.last() as PathLeg
        assertEquals("骑行起点应是地铁下车站", "上海体育馆", ride.from.name)
        assertTrue(
            "应只请求上海体育馆出口到终点的骑行，实际 ${source.rideCallKeys}",
            source.rideCallKeys.any { it.startsWith(LatLng(121.4345, 31.1845).toAmap()) },
        )
        // 原「地铁 + 公交换乘」基线仍保留
        assertTrue(result.routes.any { sr -> sr.route.hasMetro && sr.route.hasBus })
        // 都查时公交侧的结果也要保留，不能被新增的地铁截断挤掉
        assertTrue(
            "都查模式纯公交方案不应丢失",
            result.routes.any { sr -> sr.route.hasBus && !sr.route.hasMetro },
        )
    }

    @Test
    fun `地铁下车站骑行超过最远距离时放弃截断`() = runBlocking<Unit> {
        val metroTransfer = metroTransferBusRoute()
        val busDirect = threeLegRoute(firstWalkM = 200, firstWalkS = 160, vehicle = Vehicle.BUS)
        val metroExit = LatLng(121.4345, 31.1845)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(metroTransfer), 5 to listOf(busDirect)),
            rides = mapOf(
                "${metroExit.toAmap()}>${SH_DEST.location.toAmap()}" to rideRoute(16000, 4000),
            ),
        )
        val result = ok(
            plan(
                source,
                config = PlannerConfig(
                    transportMode = TransportMode.ALL,
                    maxRideM = 15_000,
                ),
            )
        )

        assertTrue(
            "骑行超过上限时不应生成地铁截断方案",
            result.routes.none { sr ->
                sr.route.hasMetro && sr.route.legs.any { it.kind == LegKind.RIDE }
            },
        )
        assertTrue(result.routes.any { sr -> sr.route.hasMetro && sr.route.hasBus })
    }

    @Test
    fun `地铁截断优先在离终点最近的中间站下车`() = runBlocking<Unit> {
        val near = org.caojun.yitang.domain.Stop.of("中间近站", LatLng(121.3200, 31.2000))
        val other = org.caojun.yitang.domain.Stop.of("中间远站", LatLng(121.3210, 31.2050))
        // 故意把近站放在 viaStops 第一个，检验按距离排序而不是按原顺序
        val metroTransfer = metroTransferBusRoute(metroVia = listOf(near, other))
        val busDirect = threeLegRoute(firstWalkM = 200, firstWalkS = 160, vehicle = Vehicle.BUS)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(
                0 to listOf(metroTransfer),
                2 to listOf(metroTransfer),
                5 to listOf(busDirect),
            ),
            rides = mapOf(
                "${near.location.toAmap()}>${SH_DEST.location.toAmap()}" to rideRoute(1200, 300),
            ),
            defaultRide = rideRoute(13000, 3200),
        )
        val result = ok(
            plan(
                source,
                config = PlannerConfig(
                    transportMode = TransportMode.ALL,
                    maxRideM = 15_000,
                ),
            )
        )

        val truncated = result.routes.firstOrNull { sr ->
            sr.route.hasMetro && !sr.route.hasBus &&
                sr.route.legs.map { it.kind } == listOf(LegKind.WALK, LegKind.TRANSIT, LegKind.RIDE)
        }
        assertNotNull("应生成中间站截断方案", truncated)
        val route = truncated!!.route
        val metro = route.legs[1] as TransitLeg
        assertEquals("应在离终点最近的中间站下车", "中间近站", metro.to.name)
        assertEquals("从起点坐到中间近站只乘 1 站", 1, metro.stationCount)
        // 中间站没有出站口，骑行从站中心出发
        val ride = route.legs.last() as PathLeg
        assertEquals(near.location.toAmap(), ride.from.location.toAmap())
        assertTrue(
            "第一笔骑行请求应来自最近中间站，实际 ${source.rideCallKeys}",
            source.rideCallKeys.first().startsWith(near.location.toAmap()),
        )
        assertTrue(
            "不该请求原换乘站的骑行",
            source.rideCallKeys.none { it.startsWith(LatLng(121.4345, 31.1845).toAmap()) },
        )
    }

    @Test
    fun `最近中间站骑行超限时换下一个候选站`() = runBlocking<Unit> {
        val near = org.caojun.yitang.domain.Stop.of("中间近站", LatLng(121.3200, 31.2000))
        val next = org.caojun.yitang.domain.Stop.of("中间次近站", LatLng(121.3210, 31.2050))
        val metroTransfer = metroTransferBusRoute(metroVia = listOf(near, next))
        val busDirect = threeLegRoute(firstWalkM = 200, firstWalkS = 160, vehicle = Vehicle.BUS)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(
                0 to listOf(metroTransfer),
                2 to listOf(metroTransfer),
                5 to listOf(busDirect),
            ),
            rides = mapOf(
                "${near.location.toAmap()}>${SH_DEST.location.toAmap()}" to rideRoute(16000, 4000),
                "${next.location.toAmap()}>${SH_DEST.location.toAmap()}" to rideRoute(1500, 380),
            ),
            defaultRide = rideRoute(13000, 3200),
        )
        val result = ok(
            plan(
                source,
                config = PlannerConfig(
                    transportMode = TransportMode.ALL,
                    maxRideM = 15_000,
                ),
            )
        )

        val truncated = result.routes.firstOrNull { sr ->
            sr.route.hasMetro && !sr.route.hasBus &&
                sr.route.legs.map { it.kind } == listOf(LegKind.WALK, LegKind.TRANSIT, LegKind.RIDE)
        }
        assertNotNull("最近站超限后应在次近站生成截断方案", truncated)
        val metro = truncated!!.route.legs[1] as TransitLeg
        assertEquals("最近站超限后应改在次近站下车", "中间次近站", metro.to.name)
        assertTrue(
            "先尝试最近站，实际 ${source.rideCallKeys}",
            source.rideCallKeys.first().startsWith(near.location.toAmap()),
        )
        assertTrue(
            "再尝试次近站",
            source.rideCallKeys.any { it.startsWith(next.location.toAmap()) },
        )
    }

    // ---------- 纯地铁提前下车省钱：查「上车站 → 提前下车站」的票价 ----------

    /** 带站点 id 的中间站，模拟高德 viaStops（去重键依赖 id）。 */
    private fun viaStop(id: String, name: String, location: LatLng) =
        org.caojun.yitang.domain.Stop(id, name, location)

    private fun pureMetroWithViaStops(
        via: List<org.caojun.yitang.domain.Stop>,
        fare: Double = 4.0,
    ): Route {
        val metroFrom = LatLng(121.4700, 31.2300)
        val metroTo = LatLng(121.4350, 31.1850)
        val metro = transitLeg(
            lineId = "M2",
            lineName = "地铁2号线(浦东1号2号航站楼--蟠祥路·国家会计学院)",
            durationS = 1200,
            from = metroFrom,
            to = metroTo,
            entrance = null,
            exit = null,
            vehicle = Vehicle.METRO,
        ).copy(
            to = viaStop("S_END", "原下车站", metroTo),
            viaStops = via,
            viaNum = via.size,
        )
        return Route.from(
            legs = listOf(
                walkLeg(300, 240, SH_ORIGIN.location, metroFrom),
                metro,
                walkLeg(100, 80, metroTo, SH_DEST.location),
            ),
            durationS = 240 + 1200 + 80,
            distanceM = 300 + 8000 + 100,
            fareYuan = fare,
            nightFlag = false,
        )
    }

    /** 模拟高德「上车站 → 提前下车站」返回的一条纯地铁方案。 */
    private fun metroFareQuote(
        to: org.caojun.yitang.domain.Stop,
        fare: Double,
        lineId: String = "M2",
        lineName: String = "地铁2号线(浦东1号2号航站楼--蟠祥路·国家会计学院)",
    ): Route {
        val from = LatLng(121.4700, 31.2300)
        val metro = transitLeg(
            lineId = lineId,
            lineName = lineName,
            durationS = 300,
            from = from,
            to = to.location,
            entrance = null,
            exit = null,
            vehicle = Vehicle.METRO,
        ).copy(to = to, viaStops = emptyList(), viaNum = 0)
        return Route.from(
            legs = listOf(walkLeg(80, 60, from, from), metro),
            durationS = 360,
            distanceM = 80 + 2000,
            fareYuan = fare,
            nightFlag = false,
        )
    }

    /** 默认的原下车站票价：与基线原票价相同（模拟高德同口径返回）。 */
    private fun originalFareQuote(base: Route): AmapResult<List<Route>> {
        val metro = base.legs.filterIsInstance<TransitLeg>().single()
        return AmapResult.ok(
            listOf(
                metroFareQuote(
                    to = metro.to,
                    fare = base.fareYuan,
                    lineId = metro.lineId,
                    lineName = metro.lineName,
                )
            )
        )
    }

    /**
     * 基线请求返回 [base]；起点是「上车站」的请求视为票价查询，
     * 记录 key 并按 [quotes] 返回。未单独指定的「原下车站」返回 [originalQuote]，
     * 默认与基线票价相同。
     */
    private fun fareQuoteSource(
        base: Route,
        quotes: Map<String, AmapResult<List<Route>>>,
        queries: MutableList<String>,
        defaultRide: Route? = rideRoute(1500, 400),
        originalQuote: AmapResult<List<Route>>? = null,
    ): FakeRouteDataSource = FakeRouteDataSource(
        transitOverride = { origin, dest, _ ->
            if (origin.name == "上车站") {
                val key = "${origin.name}>${dest.name}"
                queries += key
                quotes[key] ?: if (dest.name == "原下车站") {
                    originalQuote ?: originalFareQuote(base)
                } else {
                    AmapResult.ok(emptyList<Route>())
                }
            } else {
                AmapResult.ok(listOf(base))
            }
        },
        defaultRide = defaultRide,
    )

    @Test
    fun `纯地铁提前一站更便宜时生成省钱方案`() = runBlocking<Unit> {
        val near = viaStop("S1", "提前1站", LatLng(121.3500, 31.1900))
        val base = pureMetroWithViaStops(via = listOf(near))
        val queries = mutableListOf<String>()
        val source = fareQuoteSource(
            base = base,
            quotes = mapOf(
                "上车站>提前1站" to AmapResult.ok(listOf(metroFareQuote(near, 3.0))),
            ),
            queries = queries,
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 5_000)))

        val cheaper = result.routes.firstOrNull { sr ->
            sr.route.hasMetro && !sr.route.hasBus &&
                sr.route.legs.any { it.kind == LegKind.RIDE }
        }
        assertNotNull("应生成提前下车的省钱方案", cheaper)
        val route = cheaper!!.route
        assertEquals("票价应使用高德查询结果", 3.0, route.fareYuan, 0.001)
        val metro = route.legs.filterIsInstance<TransitLeg>().single()
        assertEquals("应提前一站下车", "提前1站", metro.to.name)
        assertEquals(
            "应先查原下车站基准，再查提前站票价，且原站只查一次",
            listOf("上车站>原下车站", "上车站>提前1站"),
            queries,
        )
        assertEquals("应只发一次骑行请求", 1, source.rideCallKeys.size)
        assertTrue("应打直达标签", PlanTag.DIRECT in cheaper.tags)
    }

    @Test
    fun `查询票价与原价相同不生成省钱方案`() = runBlocking<Unit> {
        val near = viaStop("S1", "提前1站", LatLng(121.3500, 31.1900))
        val base = pureMetroWithViaStops(via = listOf(near))
        val source = fareQuoteSource(
            base = base,
            quotes = mapOf(
                "上车站>提前1站" to AmapResult.ok(listOf(metroFareQuote(near, 4.0))),
            ),
            queries = mutableListOf(),
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 5_000)))

        assertTrue(
            "同价不应生成骑行方案",
            result.routes.none { sr -> sr.route.legs.any { it.kind == LegKind.RIDE } },
        )
        assertTrue("同价不应发骑行请求", source.rideCallKeys.isEmpty())
    }

    @Test
    fun `票价查询线路不匹配时不生成省钱方案`() = runBlocking<Unit> {
        val near = viaStop("S1", "提前1站", LatLng(121.3500, 31.1900))
        val base = pureMetroWithViaStops(via = listOf(near))
        val source = fareQuoteSource(
            base = base,
            quotes = mapOf(
                "上车站>提前1站" to AmapResult.ok(
                    listOf(metroFareQuote(near, 3.0, lineId = "M9", lineName = "地铁9号线"))
                ),
            ),
            queries = mutableListOf(),
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 5_000)))

        assertTrue(
            "线路不匹配不应生成方案",
            result.routes.none { sr -> sr.route.legs.any { it.kind == LegKind.RIDE } },
        )
        assertTrue("线路不匹配不应发骑行请求", source.rideCallKeys.isEmpty())
    }

    @Test
    fun `提前下车站超出骑行最远距离时不查票价`() = runBlocking<Unit> {
        // 三个候选站到终点都在 5km 以上
        val via = listOf(
            viaStop("S3", "远站1", LatLng(121.4000, 31.2000)),
            viaStop("S4", "远站2", LatLng(121.4050, 31.1980)),
            viaStop("S5", "远站3", LatLng(121.4100, 31.1960)),
        )
        val base = pureMetroWithViaStops(via = via)
        val queries = mutableListOf<String>()
        val source = fareQuoteSource(
            base = base,
            quotes = emptyMap(),
            queries = queries,
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 5_000)))

        assertEquals("直线已超限时只查原站基准，不查提前站", listOf("上车站>原下车站"), queries)
        assertTrue("不应发骑行请求", source.rideCallKeys.isEmpty())
        assertTrue("原方案仍应保留", result.routes.any { !it.route.hasBus })
    }

    @Test
    fun `提前一站同价提前两站更便宜时只生成两站方案`() = runBlocking<Unit> {
        val one = viaStop("S1", "提前1站", LatLng(121.3400, 31.1920))
        val two = viaStop("S2", "提前2站", LatLng(121.3550, 31.1925))
        val base = pureMetroWithViaStops(via = listOf(two, one))
        val queries = mutableListOf<String>()
        val source = fareQuoteSource(
            base = base,
            quotes = mapOf(
                "上车站>提前1站" to AmapResult.ok(listOf(metroFareQuote(one, 4.0))),
                "上车站>提前2站" to AmapResult.ok(listOf(metroFareQuote(two, 3.0))),
            ),
            queries = queries,
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 5_000)))

        val cheaper = result.routes.filter { sr ->
            sr.route.hasMetro && sr.route.legs.any { it.kind == LegKind.RIDE }
        }
        assertEquals("只应生成提前两站的方案", 1, cheaper.size)
        val metro = cheaper.single().route.legs.filterIsInstance<TransitLeg>().single()
        assertEquals("应在提前2站下车", "提前2站", metro.to.name)
        assertEquals(
            "应先查原下车站基准，再按离终点距离查提前1站、提前2站",
            listOf("上车站>原下车站", "上车站>提前1站", "上车站>提前2站"),
            queries,
        )
        assertEquals("只应给便宜的站发骑行请求", 1, source.rideCallKeys.size)
        assertTrue(
            "骑行请求应来自提前2站",
            source.rideCallKeys.first().startsWith(two.location.toAmap()),
        )
    }

    @Test
    fun `多个提前站都更便宜时全部生成`() = runBlocking<Unit> {
        val one = viaStop("S1", "提前1站", LatLng(121.3400, 31.1920))
        val two = viaStop("S2", "提前2站", LatLng(121.3550, 31.1925))
        val base = pureMetroWithViaStops(via = listOf(two, one))
        val source = fareQuoteSource(
            base = base,
            quotes = mapOf(
                "上车站>提前1站" to AmapResult.ok(listOf(metroFareQuote(one, 3.5))),
                "上车站>提前2站" to AmapResult.ok(listOf(metroFareQuote(two, 3.0))),
            ),
            queries = mutableListOf(),
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 5_000)))

        val cheaper = result.routes.filter { sr ->
            sr.route.hasMetro && sr.route.legs.any { it.kind == LegKind.RIDE }
        }
        assertEquals("两个更便宜的站都应生成方案", 2, cheaper.size)
        assertEquals(
            "票价应分别为 3.5 和 3.0",
            listOf(3.0, 3.5),
            cheaper.map { it.route.fareYuan }.sorted(),
        )
        assertEquals("两个站各发一次骑行请求", 2, source.rideCallKeys.size)
    }

    @Test
    fun `含公交换乘的地铁方案不查提前下车票价`() = runBlocking<Unit> {
        val base = metroTransferBusRoute()
        val queries = mutableListOf<String>()
        val source = fareQuoteSource(
            base = base,
            quotes = emptyMap(),
            queries = queries,
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 15_000)))

        // 换乘截断会查一次「上车站 → 截断下车站」的区间票价，
        // 但不会走纯地铁提前下车的候选站查询。
        assertEquals(listOf("上车站>上海体育馆"), queries)
        assertTrue("原换乘方案仍应保留", result.routes.any { it.route.hasBus })
    }

    @Test
    fun `地铁换乘截断后用区间纯地铁票价替换原总价`() = runBlocking<Unit> {
        // 模拟「14 号线 5 元 + 公交 2 元」的换乘基线，截断后不应再显示 7 元。
        val metroTransfer = metroTransferBusRoute().copy(fareYuan = 7.0)
        val metroStop = metroTransfer.legs.filterIsInstance<TransitLeg>().first().to
        val queries = mutableListOf<String>()
        val source = fareQuoteSource(
            base = metroTransfer,
            quotes = mapOf(
                "上车站>${metroStop.name}" to AmapResult.ok(
                    listOf(
                        metroFareQuote(
                            to = metroStop,
                            fare = 5.0,
                            lineId = "M4",
                            lineName = "地铁4号线",
                        )
                    )
                ),
            ),
            queries = queries,
            defaultRide = rideRoute(13000, 3200),
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 15_000)))

        val truncated = result.routes.firstOrNull { sr ->
            sr.route.hasMetro && !sr.route.hasBus &&
                sr.route.legs.map { it.kind } == listOf(LegKind.WALK, LegKind.TRANSIT, LegKind.RIDE)
        }
        assertNotNull("应生成地铁换乘截断方案", truncated)
        assertEquals(
            "截断后应改为区间纯地铁票价，而不是保留含公交的原总价",
            5.0,
            truncated!!.route.fareYuan,
            0.001,
        )
        assertEquals(
            "只该查一次截断下车站的区间票价",
            listOf("上车站>${metroStop.name}"),
            queries,
        )
    }

    @Test
    fun `地铁截断区间票价查询失败时保留原总价`() = runBlocking<Unit> {
        val metroTransfer = metroTransferBusRoute().copy(fareYuan = 7.0)
        val metroStop = metroTransfer.legs.filterIsInstance<TransitLeg>().first().to
        val source = fareQuoteSource(
            base = metroTransfer,
            quotes = mapOf(
                "上车站>${metroStop.name}" to AmapResult.Err("网络错误", "10001"),
            ),
            queries = mutableListOf(),
            defaultRide = rideRoute(13000, 3200),
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 15_000)))

        val truncated = result.routes.firstOrNull { sr ->
            sr.route.hasMetro && !sr.route.hasBus &&
                sr.route.legs.map { it.kind } == listOf(LegKind.WALK, LegKind.TRANSIT, LegKind.RIDE)
        }
        assertNotNull("应生成地铁换乘截断方案", truncated)
        assertEquals(
            "查询失败应回退到原方案总价",
            7.0,
            truncated!!.route.fareYuan,
            0.001,
        )
    }

    @Test
    fun `票价查询失败时跳过候选且不影响原方案`() = runBlocking<Unit> {
        val near = viaStop("S1", "提前1站", LatLng(121.3500, 31.1900))
        val base = pureMetroWithViaStops(via = listOf(near))
        val queries = mutableListOf<String>()
        val source = fareQuoteSource(
            base = base,
            quotes = mapOf(
                "上车站>提前1站" to AmapResult.Err("网络错误", "10001"),
            ),
            queries = queries,
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 5_000)))

        assertEquals(
            "原站基准正常、提前站查询失败",
            listOf("上车站>原下车站", "上车站>提前1站"),
            queries,
        )
        assertTrue(
            "查询失败不应生成骑行方案",
            result.routes.none { sr -> sr.route.legs.any { it.kind == LegKind.RIDE } },
        )
        assertTrue("原方案仍应保留", result.routes.any { !it.route.hasBus })
        assertTrue("查询失败不应发骑行请求", source.rideCallKeys.isEmpty())
    }

    @Test
    fun `原方案票价按上车站到原下车站重算`() = runBlocking<Unit> {
        val near = viaStop("S1", "提前1站", LatLng(121.3500, 31.1900))
        // 高德原方案票价偏低（3 元），实际原下车站票价为 4 元
        val base = pureMetroWithViaStops(via = listOf(near), fare = 3.0)
        val originalTo = base.legs.filterIsInstance<TransitLeg>().single().to
        val queries = mutableListOf<String>()
        val source = fareQuoteSource(
            base = base,
            quotes = mapOf(
                "上车站>原下车站" to AmapResult.ok(listOf(metroFareQuote(originalTo, 4.0))),
                "上车站>提前1站" to AmapResult.ok(listOf(metroFareQuote(near, 3.0))),
            ),
            queries = queries,
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 5_000)))

        val original = result.routes.first { sr ->
            sr.route.hasMetro && sr.route.legs.none { it.kind == LegKind.RIDE }
        }
        assertEquals("原方案票价应改为原下车站查询价", 4.0, original.route.fareYuan, 0.001)
        val cheaper = result.routes.first { sr ->
            sr.route.hasMetro && sr.route.legs.any { it.kind == LegKind.RIDE }
        }
        assertEquals("提前站票价应为查询价", 3.0, cheaper.route.fareYuan, 0.001)
        assertEquals(
            "先查原下车站基准，再查提前站；同一原站只查一次",
            listOf("上车站>原下车站", "上车站>提前1站"),
            queries,
        )
    }

    @Test
    fun `原下车站查询价更低时原方案票价下调且同价提前站不生成`() = runBlocking<Unit> {
        val near = viaStop("S1", "提前1站", LatLng(121.3500, 31.1900))
        // 高德原方案票价偏高（4 元），实际原下车站票价为 3 元
        val base = pureMetroWithViaStops(via = listOf(near), fare = 4.0)
        val originalTo = base.legs.filterIsInstance<TransitLeg>().single().to
        val source = fareQuoteSource(
            base = base,
            quotes = mapOf(
                "上车站>原下车站" to AmapResult.ok(listOf(metroFareQuote(originalTo, 3.0))),
                "上车站>提前1站" to AmapResult.ok(listOf(metroFareQuote(near, 3.0))),
            ),
            queries = mutableListOf(),
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 5_000)))

        val original = result.routes.first { sr -> !sr.route.hasBus }
        assertEquals("原方案票价应下调为原下车站查询价", 3.0, original.route.fareYuan, 0.001)
        assertTrue(
            "提前站与原下车站同价不应生成",
            result.routes.none { sr -> sr.route.legs.any { it.kind == LegKind.RIDE } },
        )
        assertTrue("同价不应发骑行请求", source.rideCallKeys.isEmpty())
    }

    @Test
    fun `原下车站票价查询失败时保留原价且跳过提前下车`() = runBlocking<Unit> {
        val near = viaStop("S1", "提前1站", LatLng(121.3500, 31.1900))
        val base = pureMetroWithViaStops(via = listOf(near), fare = 4.0)
        val queries = mutableListOf<String>()
        val source = fareQuoteSource(
            base = base,
            quotes = mapOf(
                "上车站>原下车站" to AmapResult.Err("网络错误", "10001"),
            ),
            queries = queries,
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 5_000)))

        assertEquals("原站基准失败后不应再查提前站", listOf("上车站>原下车站"), queries)
        val original = result.routes.first { sr -> !sr.route.hasBus }
        assertEquals("原方案应保留高德原票价", 4.0, original.route.fareYuan, 0.001)
        assertTrue(
            "基准不可靠时不应生成提前下车方案",
            result.routes.none { sr -> sr.route.legs.any { it.kind == LegKind.RIDE } },
        )
        assertTrue("不应发骑行请求", source.rideCallKeys.isEmpty())
    }

    @Test
    fun `原下车站查询线路不匹配时保留原价且跳过提前下车`() = runBlocking<Unit> {
        val near = viaStop("S1", "提前1站", LatLng(121.3500, 31.1900))
        val base = pureMetroWithViaStops(via = listOf(near), fare = 4.0)
        val originalTo = base.legs.filterIsInstance<TransitLeg>().single().to
        val queries = mutableListOf<String>()
        val source = fareQuoteSource(
            base = base,
            quotes = mapOf(
                "上车站>原下车站" to AmapResult.ok(
                    listOf(metroFareQuote(originalTo, 5.0, lineId = "M9", lineName = "地铁9号线"))
                ),
            ),
            queries = queries,
        )
        val result = ok(plan(source, config = PlannerConfig(maxRideM = 5_000)))

        assertEquals("原站基准不匹配后不应再查提前站", listOf("上车站>原下车站"), queries)
        val original = result.routes.first { sr -> !sr.route.hasBus }
        assertEquals("原方案应保留高德原票价", 4.0, original.route.fareYuan, 0.001)
        assertTrue(
            "基准不可靠时不应生成提前下车方案",
            result.routes.none { sr -> sr.route.legs.any { it.kind == LegKind.RIDE } },
        )
        assertTrue("不应发骑行请求", source.rideCallKeys.isEmpty())
    }

    // ---------- 都查模式 ----------

    @Test
    fun `都查模式同时请求地铁公交并保留两类方案`() = runBlocking<Unit> {
        val metro = threeLegRoute(firstWalkM = 900, firstWalkS = 800, lineId = "M1")
        val bus = threeLegRoute(
            firstWalkM = 900, firstWalkS = 800, lineId = "B1", vehicle = Vehicle.BUS
        )
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(metro), 5 to listOf(bus)),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(
            plan(source, config = PlannerConfig(transportMode = TransportMode.ALL))
        )

        assertEquals(listOf(0, 2, 2, 5), source.transitCalls)
        assertTrue("应含地铁方案", result.routes.any { it.route.hasMetro })
        assertTrue(
            "应含纯公交方案",
            result.routes.any { sr -> sr.route.hasBus && !sr.route.hasMetro },
        )
        assertEquals(2, result.baseCount)
    }

    @Test
    fun `都查模式不乘地铁基线失败不影响地铁结果`() = runBlocking<Unit> {
        val metro = threeLegRoute(firstWalkM = 900, firstWalkS = 800)
        val source = FakeRouteDataSource(
            defaultRide = rideRoute(1500, 400),
            transitOverride = { _, _, strategy ->
                when (strategy) {
                    MixedRoutePlanner.STRATEGY_NO_METRO ->
                        AmapResult.err("DAILY_QUERY_OVER_LIMIT", "10004")
                    0 -> AmapResult.ok(listOf(metro))
                    else -> AmapResult.ok(emptyList())
                }
            },
        )
        val result = ok(
            plan(source, config = PlannerConfig(transportMode = TransportMode.ALL))
        )

        assertEquals(listOf(0, 2, 2, 5), source.transitCalls)
        assertTrue("地铁方案应保留", result.routes.any { it.route.hasMetro })
    }

    @Test
    fun `都查模式同时跑公交截断与公交站枚举`() = runBlocking<Unit> {
        val firstBusTo = LatLng(121.3300, 31.1950)
        val stopPos = LatLng(121.3400, 31.2000)
        val transferBus = busTransferRoute(
            firstWalkM = 300, firstWalkS = 240, firstBusTo = firstBusTo
        )
        val busDirect = threeLegRoute(firstWalkM = 200, firstWalkS = 160, vehicle = Vehicle.BUS)
        val source = FakeRouteDataSource(
            busStops = listOf(busStop("B1", "某公交站", stopPos)),
            defaultRide = rideRoute(1500, 400),
            transitOverride = { origin, dest, strategy ->
                when {
                    strategy != MixedRoutePlanner.STRATEGY_NO_METRO ->
                        if (strategy == MixedRoutePlanner.STRATEGY_RECOMMENDED &&
                            origin.location == SH_ORIGIN.location &&
                            dest.location == SH_DEST.location
                        ) {
                            // 地铁侧给一条换乘基线（非干净直达），让地铁站枚举也被触发
                            AmapResult.ok(listOf(transferRoute()))
                        } else {
                            AmapResult.ok(emptyList())
                        }
                    dest.location == stopPos -> AmapResult.ok(listOf(busDirect))
                    origin.location == SH_ORIGIN.location &&
                        dest.location == SH_DEST.location -> AmapResult.ok(listOf(transferBus))
                    else -> AmapResult.ok(emptyList())
                }
            },
        )
        val result = ok(
            plan(source, config = PlannerConfig(transportMode = TransportMode.ALL))
        )

        assertTrue(source.busStopCalls > 0)
        assertTrue("地铁站枚举也应尝试", source.stationCalls > 0)
        assertTrue(
            "应有第一辆公交截断方案",
            result.routes.any { sr ->
                sr.route.legs.map { it.kind } == listOf(LegKind.WALK, LegKind.TRANSIT, LegKind.RIDE)
            },
        )
        assertTrue(
            "应有骑行 + 公交组合",
            result.routes.any { sr ->
                sr.route.hasBus && sr.route.legs.any { it.kind == LegKind.RIDE }
            },
        )
    }

    @Test
    fun `都查模式地铁公交各查一遍 纯公交直达不阻止地铁站枚举`() = runBlocking<Unit> {
        val station = metroStation("S1", "某地铁站", LatLng(121.4857, 31.2304))
        val directFromStation = metroCoreRoute(
            transitS = 1500,
            entrance = LatLng(121.4857, 31.2304),
            exit = SH_DEST.location,
        )
        val transferOnly = transferRoute(firstWalkM = 900, firstWalkS = 800)
        val busDirect = threeLegRoute(
            firstWalkM = 200, firstWalkS = 160, lineId = "B1", vehicle = Vehicle.BUS
        )
        val source = FakeRouteDataSource(
            defaultRide = rideRoute(1500, 400),
            stations = listOf(station),
            transitOverride = { origin, dest, strategy ->
                when {
                    strategy == MixedRoutePlanner.STRATEGY_NO_METRO ->
                        if (origin.location == SH_ORIGIN.location &&
                            dest.location == SH_DEST.location
                        ) {
                            AmapResult.ok(listOf(busDirect))
                        } else {
                            AmapResult.ok(emptyList())
                        }
                    origin.name == station.name &&
                        strategy == MixedRoutePlanner.STRATEGY_LEAST_TRANSFER ->
                        AmapResult.ok(listOf(directFromStation))
                    strategy == MixedRoutePlanner.STRATEGY_RECOMMENDED &&
                        origin.location == SH_ORIGIN.location &&
                        dest.location == SH_DEST.location ->
                        AmapResult.ok(listOf(transferOnly))
                    else -> AmapResult.ok(emptyList())
                }
            },
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.ALL)))

        assertTrue("纯公交直达存在时地铁侧仍应枚举地铁站", source.stationCalls > 0)
        assertTrue(
            "应产出地铁站枚举的「骑行 + 直达地铁」方案",
            result.routes.any { sr ->
                sr.route.hasMetro && !sr.route.hasBus && sr.route.transfers == 0 &&
                    sr.route.legs.any { it.kind == LegKind.RIDE }
            },
        )
        assertTrue(
            "公交侧方案应保留",
            result.routes.any { sr -> sr.route.hasBus && !sr.route.hasMetro },
        )
    }

    @Test
    fun `都查模式合并后按时长排序并重新打标签`() = runBlocking<Unit> {
        fun line(id: String, transitS: Int, vehicle: Vehicle) = Route.from(
            legs = listOf(
                walkLeg(200, 160, SH_ORIGIN.location, LatLng(121.4700, 31.2300)),
                transitLeg(
                    lineId = id,
                    lineName = if (vehicle == Vehicle.METRO) "地铁$id" else "公交$id",
                    durationS = transitS,
                    from = LatLng(121.4700, 31.2300),
                    to = LatLng(121.3200, 31.1940),
                    entrance = null,
                    exit = null,
                    vehicle = vehicle,
                ),
            ),
            durationS = 160 + transitS,
            distanceM = 5200,
            fareYuan = 5.0,
            nightFlag = false,
        )
        val metro = line("M1", 3000, Vehicle.METRO)
        val bus = line("B1", 600, Vehicle.BUS)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(
                0 to listOf(metro),
                5 to listOf(bus),
            ),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.ALL)))

        assertEquals(2, result.routes.size)
        val durations = result.routes.map { it.route.durationS }
        assertEquals("合并后应按时长升序", durations, durations.sorted())
        assertTrue("更快的公交应排第一", result.routes.first().route.hasBus)
        assertEquals(
            "RECOMMENDED 只留在合并后的第一条",
            listOf(true, false),
            result.routes.map { PlanTag.RECOMMENDED in it.tags },
        )
        assertTrue(
            "FASTEST 应只给合并后最快的一条",
            PlanTag.FASTEST in result.routes.first().tags,
        )
        assertTrue(
            "其他方案不应有 FASTEST",
            result.routes.drop(1).none { PlanTag.FASTEST in it.tags },
        )
    }

    @Test
    fun `都查模式地铁公交各自保留topK且合并后不再二次截断`() = runBlocking<Unit> {
        fun line(id: String, transitS: Int, vehicle: Vehicle) = Route.from(
            legs = listOf(
                walkLeg(200, 160, SH_ORIGIN.location, LatLng(121.4700, 31.2300)),
                transitLeg(
                    lineId = id,
                    lineName = if (vehicle == Vehicle.METRO) "地铁$id" else "公交$id",
                    durationS = transitS,
                    from = LatLng(121.4700, 31.2300),
                    to = LatLng(121.3200, 31.1940),
                    entrance = null,
                    exit = null,
                    vehicle = vehicle,
                ),
            ),
            durationS = 160 + transitS,
            distanceM = 5200,
            fareYuan = 5.0,
            nightFlag = false,
        )
        fun metroLine(id: String, transitS: Int) = line(id, transitS, Vehicle.METRO)
        fun busLine(id: String, transitS: Int) = line(id, transitS, Vehicle.BUS)
        val source = FakeRouteDataSource(
            byStrategy = mapOf(
                0 to listOf(
                    metroLine("M1", 3000),
                    metroLine("M2", 1000),
                    metroLine("M3", 2000),
                ),
                5 to listOf(
                    busLine("B1", 5000),
                    busLine("B2", 100),
                    busLine("B3", 4000),
                ),
            ),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(
            plan(source, config = PlannerConfig(transportMode = TransportMode.ALL, topK = 2))
        )

        // 两边各取 topK=2：地铁 M2/M3、公交 B2/B3，合并后 4 条都能保留
        assertEquals(4, result.routes.size)
        assertEquals("baseCount 为两边基线数之和", 6, result.baseCount)
        assertTrue("应保留地铁方案", result.routes.any { it.route.hasMetro && !it.route.hasBus })
        assertTrue("应保留纯公交方案", result.routes.any { it.route.hasBus && !it.route.hasMetro })
        val durations = result.routes.map { it.route.durationS }
        assertEquals("合并后仍按时长升序", durations, durations.sorted())
        assertEquals(listOf(260, 1160, 2160, 4160), durations)
    }

    @Test
    fun `都查模式地铁基线失败时仍返回公交结果`() = runBlocking<Unit> {
        val busDirect = threeLegRoute(
            firstWalkM = 200, firstWalkS = 160, lineId = "B1", vehicle = Vehicle.BUS
        )
        val source = FakeRouteDataSource(
            defaultRide = rideRoute(1500, 400),
            transitOverride = { _, _, strategy ->
                when (strategy) {
                    MixedRoutePlanner.STRATEGY_NO_METRO -> AmapResult.ok(listOf(busDirect))
                    else -> AmapResult.err("DAILY_QUERY_OVER_LIMIT", "10004")
                }
            },
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.ALL)))

        // 地铁侧在 strategy=0 就失败，不再请求 2；公交侧照常请求 5
        assertEquals(listOf(0, 5), source.transitCalls)
        assertTrue("应返回公交方案", result.routes.isNotEmpty())
        assertTrue(result.routes.all { it.route.hasBus && !it.route.hasMetro })
    }

    @Test
    fun `都查模式两边都失败时返回错误`() = runBlocking<Unit> {
        val source = FakeRouteDataSource(
            transitOverride = { _, _, _ ->
                AmapResult.err("DAILY_QUERY_OVER_LIMIT", "10004")
            },
        )
        val result = plan(source, config = PlannerConfig(transportMode = TransportMode.ALL))

        assertTrue("两边都失败应返回错误", result is AmapResult.Err)
        assertEquals(listOf(0, 5), source.transitCalls)
        assertEquals(
            "优先返回地铁侧错误",
            "10004",
            (result as AmapResult.Err).infocode,
        )
    }

    // ---------- 单查模式换乘结果最多 3 条 ----------

    @Test
    fun `单查地铁原始方案最多3条 截断出的0换乘全部保留`() = runBlocking<Unit> {
        fun metroTransferWithBus(id: String, metroS: Int): Route = Route.from(
            legs = listOf(
                walkLeg(300, 240, SH_ORIGIN.location, LatLng(121.4700, 31.2300)),
                transitLeg(
                    lineId = id,
                    lineName = "地铁$id",
                    durationS = metroS,
                    from = LatLng(121.4700, 31.2300),
                    to = LatLng(121.3300, 31.1950),
                    entrance = LatLng(121.475884, 31.231844),
                    exit = LatLng(121.3300, 31.1950),
                ),
                walkLeg(600, 480, LatLng(121.3300, 31.1950), LatLng(121.3000, 31.1940)),
                transitLeg(
                    lineId = "${id}B",
                    lineName = "公交$id",
                    durationS = 500,
                    from = LatLng(121.3000, 31.1940),
                    to = SH_DEST.location,
                    entrance = null,
                    exit = null,
                    vehicle = Vehicle.BUS,
                ),
                walkLeg(100, 80, SH_DEST.location, SH_DEST.location),
            ),
            durationS = 240 + metroS + 480 + 500 + 80,
            distanceM = 300 + 8000 + 600 + 3000 + 100,
            fareYuan = 5.0,
            nightFlag = false,
        )
        val baselines = listOf(
            metroTransferWithBus("M1", 1000),
            metroTransferWithBus("M2", 2000),
            metroTransferWithBus("M3", 3000),
            metroTransferWithBus("M4", 4000),
            metroTransferWithBus("M5", 5000),
        )
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to baselines),
            defaultRide = rideRoute(1200, 300),
        )
        val result = ok(plan(source))

        val transfers = result.routes.filter { it.route.transfers > 0 }
        assertEquals("原始方案最多保留 3 条", 3, transfers.size)
        assertEquals(
            "只保留高德原始基线里时长最短的 3 条",
            listOf("M1", "M2", "M3"),
            transfers.map { sr ->
                sr.route.legs.filterIsInstance<TransitLeg>().first().lineId
            },
        )
        // 规划过程不变：对全部换乘基线都做了截断，截断出的 0 换乘方案全部保留
        assertEquals(
            "截断出的 0 换乘方案不受 3 条限制",
            5,
            result.routes.count { sr ->
                sr.route.transfers == 0 &&
                    sr.route.hasMetro && !sr.route.hasBus &&
                    sr.route.legs.last().kind == LegKind.RIDE
            },
        )
        // 5 条截断的骑行起终点相同（同一站到终点），骑行结果命中缓存只请求一次
        assertEquals(1, source.rideCallKeys.size)
        assertEquals("5 条截断方案都计入替换统计", 5, result.substitutionCount)
    }

    @Test
    fun `单查公交原始方案最多3条 截断出的0换乘全部保留`() = runBlocking<Unit> {
        fun busTransfer(id: String, firstS: Int): Route = Route.from(
            legs = listOf(
                walkLeg(300, 240, SH_ORIGIN.location, LatLng(121.4700, 31.2300)),
                transitLeg(
                    lineId = id,
                    lineName = "公交$id",
                    durationS = firstS,
                    from = LatLng(121.4700, 31.2300),
                    to = LatLng(121.3300, 31.1950),
                    entrance = null,
                    exit = null,
                    vehicle = Vehicle.BUS,
                ),
                walkLeg(100, 80, LatLng(121.3300, 31.1950), LatLng(121.3200, 31.1940)),
                transitLeg(
                    lineId = "${id}B",
                    lineName = "公交${id}B",
                    durationS = 600,
                    from = LatLng(121.3200, 31.1940),
                    to = SH_DEST.location,
                    entrance = null,
                    exit = null,
                    vehicle = Vehicle.BUS,
                ),
                walkLeg(100, 80, SH_DEST.location, SH_DEST.location),
            ),
            durationS = 240 + firstS + 80 + 600 + 80,
            distanceM = 300 + 3600 + 100 + 2200 + 100,
            fareYuan = 4.0,
            nightFlag = false,
        )
        val source = FakeRouteDataSource(
            byStrategy = mapOf(
                5 to listOf(
                    busTransfer("B1", 1000),
                    busTransfer("B2", 2000),
                    busTransfer("B3", 3000),
                    busTransfer("B4", 4000),
                    busTransfer("B5", 5000),
                )
            ),
            defaultRide = rideRoute(1200, 300),
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.BUS)))

        val transfers = result.routes.filter { it.route.transfers > 0 }
        assertEquals("公交原始方案最多保留 3 条", 3, transfers.size)
        assertEquals(
            "只保留高德原始基线里时长最短的 3 条",
            listOf("B1", "B2", "B3"),
            transfers.map { sr ->
                sr.route.legs.filterIsInstance<TransitLeg>().first().lineId
            },
        )
        assertEquals(
            "5 条基线的截断 0 换乘方案全部保留",
            5,
            result.routes.count { sr ->
                sr.route.transfers == 0 && sr.route.hasBus && !sr.route.hasMetro &&
                    sr.route.legs.last().kind == LegKind.RIDE
            },
        )
        // 5 条截断的骑行起终点相同，骑行结果命中缓存只请求一次
        assertEquals(1, source.rideCallKeys.size)
        assertEquals("5 条截断方案都计入替换统计", 5, result.substitutionCount)
    }

    @Test
    fun `单查含打车的换乘基线 打车替换后仍进入换乘候选`() = runBlocking<Unit> {
        val mid1 = LatLng(121.4700, 31.2300)
        val mid2 = LatLng(121.3200, 31.1940)
        val base = Route.from(
            legs = listOf(
                walkLeg(300, 240, SH_ORIGIN.location, mid1),
                transitLeg(lineId = "A", durationS = 700, from = mid1, to = SH_DEST.location),
                transitLeg(lineId = "B", durationS = 700, from = mid1, to = mid2),
                walkLeg(100, 80, mid2, SH_DEST.location),
                taxiLeg(distanceM = 1500, durationS = 300, fare = 12.0),
            ),
            durationS = 240 + 700 + 700 + 80 + 300,
            distanceM = 300 + 8000 + 6000 + 100 + 1500,
            fareYuan = 16.0,
            nightFlag = false,
        )
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(base)),
            defaultRide = rideRoute(1500, 300),
        )
        val result = ok(plan(source))

        assertTrue(
            "不应出现仍含打车的方案",
            result.routes.none { sr -> sr.route.legs.any { it is org.caojun.yitang.domain.TaxiLeg } },
        )
        val replaced = result.routes.filter { it.route.transfers > 0 }
        assertEquals("打车替换后的换乘方案应保留 1 条", 1, replaced.size)
        assertTrue(
            "替换后应为两段地铁 + 骑行",
            replaced.single().route.legs.any { it.kind == LegKind.RIDE },
        )
    }

    @Test
    fun `结果过滤按原始方案整体最优3条 本地0换乘不占名额`() = runBlocking<Unit> {
        fun transfer(id: String, firstS: Int, secondS: Int): Route = Route.from(
            legs = listOf(
                walkLeg(200, 160, SH_ORIGIN.location, LatLng(121.4700, 31.2300)),
                transitLeg(
                    lineId = id,
                    lineName = "地铁$id",
                    durationS = firstS,
                    from = LatLng(121.4700, 31.2300),
                    to = LatLng(121.3200, 31.1940),
                    entrance = null,
                    exit = null,
                ),
                transitLeg(
                    lineId = "${id}B",
                    lineName = "地铁${id}B",
                    durationS = secondS,
                    from = LatLng(121.3200, 31.1940),
                    to = SH_DEST.location,
                    entrance = null,
                    exit = null,
                ),
            ),
            durationS = 160 + firstS + secondS,
            distanceM = 10200,
            fareYuan = 5.0,
            nightFlag = false,
        )
        // 高德原始方案共 4 条：1 条直达（也参与整体最优 3 条评选）+ 3 条换乘
        val direct = threeLegRoute(
            firstWalkM = 900,
            firstWalkS = 100,
            lastWalkM = 100,
            lastWalkS = 80,
            transitS = 300,
            lineId = "D1",
        )
        val source = FakeRouteDataSource(
            byStrategy = mapOf(
                0 to listOf(
                    direct,
                    transfer("T1", 400, 200), // 760s
                    transfer("T2", 600, 200), // 960s
                    transfer("T3", 800, 200), // 1160s
                )
            ),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source))

        // 原始整体前 3：D1(480s)、T1(760s)、T2(960s)；T3 排第 4 被去掉
        val originalIds = result.routes
            .filter { sr -> sr.route.transfers > 0 || sr.route.legs.none { it.kind == LegKind.RIDE } }
            .map { sr -> sr.route.legs.filterIsInstance<TransitLeg>().first().lineId }
        assertEquals(listOf("D1", "T1", "T2"), originalIds)
        // 本地生成的 0 换乘变体（D1 首段步行换骑行）保留，不占原始 3 条名额
        assertEquals(
            1,
            result.routes.count { sr ->
                sr.route.transfers == 0 && sr.route.legs.any { it.kind == LegKind.RIDE }
            },
        )
        // 本地生成的换乘变体不展示：换乘方案只有原始 T1/T2 两条
        assertEquals(2, result.routes.count { it.route.transfers > 0 })
        assertTrue("T3 应被原始方案整体前 3 过滤掉", result.routes.none { sr ->
            sr.route.legs.filterIsInstance<TransitLeg>().any { it.lineId == "T3" }
        })
    }

    @Test
    fun `都查结果等于单查地铁与单查公交合并 每边原始方案最多3条`() = runBlocking<Unit> {
        fun transferLine(
            prefix: String,
            vehicle: Vehicle,
            id: String,
            firstS: Int,
            secondS: Int,
        ): Route = Route.from(
            legs = listOf(
                walkLeg(200, 160, SH_ORIGIN.location, LatLng(121.4700, 31.2300)),
                transitLeg(
                    lineId = "$prefix$id",
                    lineName = "${if (vehicle == Vehicle.METRO) "地铁" else "公交"}$id",
                    durationS = firstS,
                    from = LatLng(121.4700, 31.2300),
                    to = LatLng(121.3200, 31.1940),
                    entrance = null,
                    exit = null,
                    vehicle = vehicle,
                ),
                transitLeg(
                    lineId = "$prefix${id}B",
                    lineName = "${if (vehicle == Vehicle.METRO) "地铁" else "公交"}${id}B",
                    durationS = secondS,
                    from = LatLng(121.3200, 31.1940),
                    to = SH_DEST.location,
                    entrance = null,
                    exit = null,
                    vehicle = vehicle,
                ),
            ),
            durationS = 160 + firstS + secondS,
            distanceM = 200 + 5000 + 5000,
            fareYuan = 5.0,
            nightFlag = false,
        )
        val metro = (1..5).map { i ->
            transferLine("M", Vehicle.METRO, "M$i", 1000 * i, 500)
        }
        val bus = (1..5).map { i ->
            transferLine("B", Vehicle.BUS, "B$i", 1000 * i, 500)
        }
        // 不给骑行结果，保证结果只来自两边的高德原始基线
        val singleMetro = ok(
            plan(
                FakeRouteDataSource(byStrategy = mapOf(0 to metro), defaultRide = null),
                config = PlannerConfig(transportMode = TransportMode.METRO),
            )
        )
        val singleBus = ok(
            plan(
                FakeRouteDataSource(byStrategy = mapOf(5 to bus), defaultRide = null),
                config = PlannerConfig(transportMode = TransportMode.BUS),
            )
        )
        assertEquals("单查地铁原始方案最多 3 条", 3, singleMetro.routes.size)
        assertEquals("单查公交原始方案最多 3 条", 3, singleBus.routes.size)
        assertEquals(
            listOf("MM1", "MM2", "MM3"),
            singleMetro.routes.map { sr ->
                sr.route.legs.filterIsInstance<TransitLeg>().first().lineId
            },
        )
        assertEquals(
            listOf("BB1", "BB2", "BB3"),
            singleBus.routes.map { sr ->
                sr.route.legs.filterIsInstance<TransitLeg>().first().lineId
            },
        )

        val allSource = FakeRouteDataSource(byStrategy = mapOf(0 to metro, 5 to bus), defaultRide = null)
        val result = ok(plan(allSource, config = PlannerConfig(transportMode = TransportMode.ALL)))

        // 有地铁方案时都查隐藏公交换乘原始方案，只留地铁侧 3 条
        assertEquals("有地铁时都查只保留地铁侧 3 条", singleMetro.routes.size, result.routes.size)
        assertEquals("应保留地铁侧 3 条原始方案", 3, result.routes.count { it.route.hasMetro })
        assertEquals("有地铁时不展示公交换乘方案", 0, result.routes.count { it.route.hasBus })
        val allIds = result.routes.map { sr ->
            sr.route.legs.filterIsInstance<TransitLeg>().first().lineId
        }.toSet()
        assertEquals(setOf("MM1", "MM2", "MM3"), allIds)

        // 高德没有地铁方案（只有公交）时，才保留公交换乘方案
        val noMetroSource = FakeRouteDataSource(
            byStrategy = mapOf(5 to bus),
            defaultRide = null,
        )
        val noMetroResult = ok(
            plan(noMetroSource, config = PlannerConfig(transportMode = TransportMode.ALL))
        )
        assertEquals("无地铁时应保留公交侧全部 3 条原始方案", singleBus.routes.size, noMetroResult.routes.size)
        assertEquals("应保留公交侧 3 条原始方案", 3, noMetroResult.routes.count { it.route.hasBus })
        assertTrue(
            "无地铁时保留的公交换乘方案应与单查公交一致",
            noMetroResult.routes.all { it.route.transfers > 0 },
        )
    }

    @Test
    fun `都查有地铁时公交0换乘保留 换乘原始方案隐藏`() = runBlocking<Unit> {
        fun busTransfer(id: String, firstS: Int, secondS: Int): Route = Route.from(
            legs = listOf(
                walkLeg(200, 160, SH_ORIGIN.location, LatLng(121.4700, 31.2300)),
                transitLeg(
                    lineId = id,
                    lineName = "公交$id",
                    durationS = firstS,
                    from = LatLng(121.4700, 31.2300),
                    to = LatLng(121.3300, 31.1950),
                    entrance = null,
                    exit = null,
                    vehicle = Vehicle.BUS,
                ),
                walkLeg(100, 80, LatLng(121.3300, 31.1950), LatLng(121.3200, 31.1940)),
                transitLeg(
                    lineId = "${id}B",
                    lineName = "公交${id}B",
                    durationS = secondS,
                    from = LatLng(121.3200, 31.1940),
                    to = SH_DEST.location,
                    entrance = null,
                    exit = null,
                    vehicle = Vehicle.BUS,
                ),
            ),
            durationS = 160 + firstS + 80 + secondS,
            distanceM = 8000,
            fareYuan = 4.0,
            nightFlag = false,
        )
        val metro = threeLegRoute(firstWalkM = 200, firstWalkS = 160, lineId = "M1")
        val busDirect = threeLegRoute(
            firstWalkM = 200,
            firstWalkS = 160,
            lineId = "BD",
            vehicle = Vehicle.BUS,
            entrance = null,
            exit = null,
        )
        val source = FakeRouteDataSource(
            byStrategy = mapOf(
                0 to listOf(metro),
                5 to listOf(busDirect, busTransfer("BT", 800, 300)),
            ),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.ALL)))

        assertTrue("应保留地铁方案", result.routes.any { it.route.hasMetro })
        assertTrue(
            "公交 0 换乘直达应保留",
            result.routes.any { sr ->
                sr.route.hasBus && !sr.route.hasMetro && sr.route.transfers == 0 &&
                    sr.route.legs.filterIsInstance<TransitLeg>().any { it.lineId == "BD" }
            },
        )
        assertTrue(
            "公交换乘原始方案不展示",
            result.routes.none { it.route.hasBus && it.route.transfers > 0 },
        )
        assertTrue(
            "不应留下两段公交的原始换乘方案",
            result.routes.none { sr -> sr.route.legs.count { it is TransitLeg } > 1 },
        )
    }

    @Test
    fun `都查有地铁时保留首辆公交截断的一趟公交加骑行`() = runBlocking<Unit> {
        val firstBusTo = LatLng(121.3300, 31.1950)
        val transferBus = busTransferRoute(firstWalkM = 300, firstWalkS = 240, firstBusTo = firstBusTo)
        val metro = threeLegRoute(firstWalkM = 200, firstWalkS = 160, lineId = "M1")
        val source = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(metro), 5 to listOf(transferBus)),
            defaultRide = rideRoute(1500, 400),
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.ALL)))

        assertTrue("应保留地铁方案", result.routes.any { it.route.hasMetro })
        val truncated = result.routes.firstOrNull { sr ->
            sr.route.hasBus && !sr.route.hasMetro && sr.route.transfers == 0 &&
                sr.route.legs.last().kind == LegKind.RIDE
        }
        assertNotNull("应保留首辆公交截断出的「一趟公交 + 骑行」", truncated)
        assertEquals("只剩第一辆公交", 1, truncated!!.route.legs.count { it is TransitLeg })
        assertEquals("起点是公交下车站", firstBusTo, (truncated.route.legs.last() as PathLeg).from.location)
        assertTrue(
            "原始公交换乘方案不展示",
            result.routes.none { it.route.hasBus && it.route.transfers > 0 },
        )
    }

    @Test
    fun `公交0换乘查不到时扩大起点侧公交站候选`() = runBlocking<Unit> {
        val stops = listOf(
            busStop("B1", "近站1", LatLng(121.4737, 31.2364)),
            busStop("B2", "近站2", LatLng(121.4737, 31.2382)),
            busStop("B3", "近站3", LatLng(121.4737, 31.2400)),
            busStop("B4", "远站4", LatLng(121.4737, 31.2430)),
            busStop("B5", "远站5", LatLng(121.4737, 31.2460)),
        )
        val directBus = threeLegRoute(
            firstWalkM = 200,
            firstWalkS = 160,
            lastWalkM = 120,
            lastWalkS = 96,
            vehicle = Vehicle.BUS,
        )
        val checkedOrigins = mutableListOf<String>()
        val farNames = setOf("远站4", "远站5")
        val nearNames = setOf("近站1", "近站2", "近站3")
        val source = FakeRouteDataSource(
            busStops = stops,
            defaultRide = rideRoute(1500, 400),
            transitOverride = { origin, dest, strategy ->
                if (strategy == MixedRoutePlanner.STRATEGY_NO_METRO &&
                    dest.location == SH_DEST.location &&
                    (origin.name in nearNames || origin.name in farNames)
                ) {
                    checkedOrigins += origin.name
                    if (origin.name in farNames) AmapResult.ok(listOf(directBus))
                    else AmapResult.ok(emptyList())
                } else {
                    AmapResult.ok(emptyList())
                }
            },
        )
        val result = ok(plan(source, config = PlannerConfig(transportMode = TransportMode.BUS)))

        assertEquals("先查最近的 3 站，0 换乘查不到再查远站", 5, checkedOrigins.size)
        assertEquals(listOf("近站1", "近站2", "近站3"), checkedOrigins.take(3))
        assertTrue("应扩大到第 4 个站", checkedOrigins.drop(3).any { it == "远站4" })
        val picked = result.routes.firstOrNull { sr ->
            sr.route.hasBus && !sr.route.hasMetro && sr.route.transfers == 0 &&
                sr.route.legs.any { it.kind == LegKind.RIDE }
        }
        assertNotNull("应拼出「骑行到远站 + 一趟公交到终点」", picked)
        assertTrue(
            "骑行应接到上车站",
            source.rideCallKeys.isNotEmpty(),
        )
    }
}
