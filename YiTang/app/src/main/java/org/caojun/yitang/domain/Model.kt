package org.caojun.yitang.domain

/**
 * 高德一律使用 GCJ-02 坐标，字段顺序经度在前。
 */
data class LatLng(val lng: Double, val lat: Double) {
    /** 拼成高德 API 要的 "lng,lat" */
    fun toAmap(): String = "$lng,$lat"
}

/** 站点或地点。id 为空表示临时点（起终点、换乘点）。 */
data class Stop(
    val id: String,
    val name: String,
    val location: LatLng,
) {
    companion object {
        fun of(name: String, location: LatLng) = Stop("", name, location)
    }
}

/** 带名称的坐标：地铁出入口、出站口等。 */
data class NamedLocation(val name: String, val location: LatLng)

/** 单条导航指令。 */
data class NavStep(
    val instruction: String,
    val roadName: String,
    val distanceM: Int,
    val durationS: Int,
    /** 右转 / 左转 / 直行 …，轻量导航的转向提示来源 */
    val action: String,
    val walkType: Int?,
    val polyline: List<LatLng>,
)

enum class LegKind { WALK, RIDE, TRANSIT, TRAIN, TAXI }

/**
 * 公交工具类型，由 busline.type 映射。
 *
 * [aliases] 是高德返回的原始类型名片段（「地铁线路」「快速公交系统」…），
 * **声明顺序即匹配优先级**：
 * - 「快速公交」也含「公交」，所以 BRT 必须排在 BUS 前；
 * - 「无轨电车」「有轨电车」只含「轨」不含「轨道」，但电车仍要排在 METRO 前，
 *   防止以后有人往 METRO 里加「轨」时误判。
 */
enum class Vehicle(val aliases: List<String>) {
    METRO(listOf("地铁", "轨道")),
    TRAM(listOf("无轨电车", "有轨电车")),
    BRT(listOf("快速公交", "BRT")),
    BUS(listOf("公交", "客车")),
    OTHER(emptyList());

    fun matches(lineType: String): Boolean = aliases.any { lineType.contains(it) }

    companion object {
        /** 由 busline.type 映射工具类型，未命中返回 [OTHER]。 */
        fun of(lineType: String): Vehicle =
            entries.firstOrNull { it.matches(lineType) } ?: OTHER
    }
}

/**
 * 一条路线中的单段。[from] / [to] 对步行段名字可能为空，
 * UI 层用相邻乘车段的上下车站名补全。
 */
sealed interface Leg {
    val kind: LegKind
    val from: Stop
    val to: Stop
    val distanceM: Int
    val durationS: Int
    val polyline: List<LatLng>
    /** 是否「坐在车上」，换乘次数按它统计（打车不算换乘）。 */
    val onBoard: Boolean get() = false
}

/**
 * 步行段 / 骑行段。两者结构完全一致，靠 [kind] 区分。
 */
data class PathLeg(
    override val kind: LegKind,
    override val from: Stop,
    override val to: Stop,
    override val distanceM: Int,
    override val durationS: Int,
    override val polyline: List<LatLng>,
    val steps: List<NavStep>,
) : Leg {
    init {
        require(kind == LegKind.WALK || kind == LegKind.RIDE) {
            "PathLeg must be WALK or RIDE, was $kind"
        }
    }
}

/**
 * 地铁 / 公交乘车段。
 *
 * 实测要点：地铁分段在 `segments[].bus.buslines[]` 里，靠 [lineType]（如「地铁线路」）
 * 区分，**不走 `railway` 字段**（那个只承载跨城火车）。
 */
data class TransitLeg(
    override val kind: LegKind = LegKind.TRANSIT,
    override val from: Stop,
    override val to: Stop,
    override val distanceM: Int,
    override val durationS: Int,
    override val polyline: List<LatLng>,
    val lineId: String,
    val lineName: String,
    /** 高德原始 type：「地铁线路」「普通公交线路」「快速公交系统」「无轨电车」… */
    val lineType: String,
    val vehicle: Vehicle,
    /** 中间站，不含上下车站 */
    val viaStops: List<Stop>,
    /** 高德 via_num，等于 viaStops.size */
    val viaNum: Int,
    /** 首班车 HHMM，如 "0537"；空串表示未知 */
    val firstTrainTime: String,
    /** 末班车 HHMM，如 "2330" */
    val lastTrainTime: String,
    /** 上车口（地铁出入口），骑行接驳的落点 */
    val boardingEntrance: NamedLocation?,
    /** 下车出口 */
    val alightingExit: NamedLocation?,
) : Leg {
    override val onBoard: Boolean get() = true

    val isMetro: Boolean get() = vehicle == Vehicle.METRO

    /** 乘坐站数（含下车站，不含上车站）。via_stops 缺失时退回 via_num。 */
    val stationCount: Int
        get() = if (viaStops.isNotEmpty()) viaStops.size + 1 else viaNum + 1
}

/** 跨城火车段。 */
data class TrainLeg(
    override val kind: LegKind = LegKind.TRAIN,
    override val from: Stop,
    override val to: Stop,
    override val distanceM: Int,
    override val durationS: Int,
    override val polyline: List<LatLng>,
    /** 车次，如 G7024 */
    val tripNo: String,
    /** 高德原始 type：「G字头的高铁火车」「Z字头的直达特快火车」… */
    val trainType: String,
    /** 发车 HHMM */
    val departTime: String,
    /** 到达 HHMM */
    val arriveTime: String,
    val spaces: List<FareSpace>,
) : Leg {
    override val onBoard: Boolean get() = true
}

/** 席别与票价。 */
data class FareSpace(val name: String, val priceYuan: Double)

/** 打车段。不算换乘，所以 [onBoard] 为 false。 */
data class TaxiLeg(
    override val kind: LegKind = LegKind.TAXI,
    override val from: Stop,
    override val to: Stop,
    override val distanceM: Int,
    override val durationS: Int,
    override val polyline: List<LatLng>,
    val fareYuan: Double,
) : Leg

/** 一条完整路线。 */
data class Route(
    val legs: List<Leg>,
    /** API 给的总时长（含等车）；缺失时由 legs 累加 */
    val durationS: Int,
    val distanceM: Int,
    val walkDistanceM: Int,
    val rideDistanceM: Int,
    val fareYuan: Double,
    val nightFlag: Boolean,
) {
    /** 换乘次数 = 乘车段数 - 1，不足 1 段记 0。 */
    val transfers: Int
        get() = legs.count { it.onBoard }.let { if (it <= 1) 0 else it - 1 }

    val hasMetro: Boolean get() = legs.any { it is TransitLeg && it.isMetro }

    /** 是否含非地铁的公共交通段（公交 / 电车 / BRT）。 */
    val hasBus: Boolean get() = legs.any { it is TransitLeg && it.vehicle != Vehicle.METRO }

    val hasTrain: Boolean get() = legs.any { it is TrainLeg }

    companion object {
        fun from(
            legs: List<Leg>,
            durationS: Int?,
            distanceM: Int?,
            fareYuan: Double,
            nightFlag: Boolean,
        ): Route = Route(
            legs = legs,
            durationS = durationS ?: legs.sumOf { it.durationS },
            distanceM = distanceM ?: legs.sumOf { it.distanceM },
            walkDistanceM = legs.filter { it.kind == LegKind.WALK }.sumOf { it.distanceM },
            rideDistanceM = legs.filter { it.kind == LegKind.RIDE }.sumOf { it.distanceM },
            fareYuan = fareYuan,
            nightFlag = nightFlag,
        )
    }
}

/** 周边站点：地铁站 / 地铁出入口 / 公交站（POI typecode 150500 / 150501 / 150700）。 */
data class TransitStop(
    val id: String,
    val name: String,
    val location: LatLng,
    /** 站点类型：地铁站、地铁出入口或公交站 */
    val kind: PoiKind,
    /** 出入口所属站点 id */
    val parentId: String = "",
) {
    /** 派生属性，调用方（planner、UI）不用关心 [PoiKind] 的枚举名 */
    val isEntrance: Boolean get() = kind == PoiKind.ENTRANCE
}

