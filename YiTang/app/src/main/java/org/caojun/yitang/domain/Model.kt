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

/** 公交工具类型，由 busline.type 映射。 */
enum class Vehicle { METRO, BUS, BRT, TRAM, OTHER }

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
            "PathLeg 只能是 WALK 或 RIDE，实际 $kind"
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

/** 地铁站或其出入口（POI typecode 150500 / 150501）。 */
data class MetroStation(
    val id: String,
    val name: String,
    val location: LatLng,
    /** true = 出入口（150501），false = 站点（150500） */
    val isEntrance: Boolean,
    /** 出入口所属站点 id */
    val parentId: String = "",
)

/**
 * 由 busline.type 映射工具类型。
 * 「轨道交通2号线」「轨道1号线」这类也按地铁算。
 */
fun vehicleOf(lineType: String): Vehicle = when {
    lineType.contains("地铁") || lineType.contains("轨道") -> Vehicle.METRO
    lineType.contains("无轨电车") || lineType.contains("有轨电车") -> Vehicle.TRAM
    lineType.contains("快速公交") || lineType.contains("BRT") -> Vehicle.BRT
    lineType.contains("公交") || lineType.contains("客车") -> Vehicle.BUS
    else -> Vehicle.OTHER
}
