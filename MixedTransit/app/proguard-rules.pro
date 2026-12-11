# 高德 3D 地图
-keep class com.amap.api.maps.**{*;}
-keep class com.autonavi.**{*;}
-keep class com.amap.api.trace.**{*;}

# 高德定位
-keep class com.amap.api.location.**{*;}
-keep class com.amap.api.fence.**{*;}
-keep class com.autonavi.aps.amapapi.model.**{*;}

# 高德搜索（POI / 输入提示 / 逆地理）
-keep class com.amap.api.services.**{*;}

-dontwarn com.amap.api.**
-dontwarn com.autonavi.**
