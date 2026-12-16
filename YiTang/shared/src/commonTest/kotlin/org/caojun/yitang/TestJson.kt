package org.caojun.yitang

/**
 * 跨平台（JVM + JS）测试用的最小高德响应样本。
 * 与真实 fixture 结构保持一致，但字段精简，方便在 commonTest 内联。
 */
internal val TRANSIT_JSON = """
{"status":"1","info":"OK","infocode":"10000","route":{"transits":[
  {"cost":{"duration":"1200","transit_fee":"4.0"},"distance":"8000","nightflag":"0","segments":[
    {"walking":{"origin":"121.4737,31.2304","destination":"121.4740,31.2320","distance":"1000","cost":{"duration":"800"},"steps":[]},
     "bus":{"buslines":[
       {"id":"L1","name":"地铁1号线","type":"地铁","distance":"8000",
        "polyline":{"polyline":"121.4740,31.2320;121.4800,31.2250;121.4900,31.2200"},
        "departure_stop":{"id":"S1","name":"人民广场","location":"121.4740,31.2320"},
        "arrival_stop":{"id":"S2","name":"徐家汇","location":"121.4900,31.2200"},
        "via_stops":[{"id":"S3","name":"衡山路","location":"121.4800,31.2250"}],
        "via_num":"1","cost":{"duration":"900"}}
     ]}},
    {"walking":{"origin":"121.4900,31.2200","destination":"121.3199,31.1944","distance":"120","cost":{"duration":"100"},"steps":[]}}
  ]}
]}
}
""".trimIndent()

internal val BICYCLE_JSON = """
{"status":"1","info":"OK","infocode":"10000","route":{"paths":[
  {"distance":"1200","duration":"300","steps":[
    {"instruction":"沿西藏中路骑行","road_name":"西藏中路","distance":"1200","step_distance":"1200","polyline":"121.4737,31.2304;121.4760,31.2312;121.4740,31.2320","cost":{"duration":"300"},"navi":{"action":"直行"}}
  ]}
]}}
""".trimIndent()

internal val EMPTY_POIS_JSON =
    """{"status":"1","info":"OK","infocode":"10000","pois":[]}"""

internal val TRANSIT_POIS_JSON = """
{"status":"1","info":"OK","infocode":"10000","pois":[
  {"id":"P1","name":"人民广场站","typecode":"150500","location":"121.4737,31.2304"},
  {"id":"P2","name":"人民广场站1号口","typecode":"150501","location":"121.4730,31.2309","parent":"P1"},
  {"id":"P3","name":"人民广场公交站","typecode":"150700","location":"121.4732,31.2301"},
  {"id":"P4","name":"快速公交站","typecode":"150704","location":"121.4733,31.2302"}
]}
""".trimIndent()

internal val PLAN_REQUEST_JSON = """
{"webKey":"TEST_KEY",
 "origin":{"name":"人民广场","lng":121.4737,"lat":31.2304,"cityCode":"021"},
 "destination":{"name":"徐家汇","lng":121.4900,"lat":31.2200,"cityCode":"021"},
 "settings":{"minWalkM":800,"maxRideM":5000,"rideSpeedKmh":15,"minWalkEnabled":true,"maxRideEnabled":true,"rideSpeedEnabled":true,"stationEnumEnabled":true,"transportMode":"METRO"}}
""".trimIndent()

/** 按 URL 分发的最小假高德传输实现（JVM 与 JS 共用）。 */
internal fun fakeHttpBody(url: String): String = when {
    url.contains("/v5/direction/transit/integrated") -> TRANSIT_JSON
    url.contains("/v5/direction/bicycling") -> BICYCLE_JSON
    url.contains("/v5/direction/walking") -> BICYCLE_JSON
    url.contains("/v3/place/around") -> EMPTY_POIS_JSON
    else -> TRANSIT_JSON
}
