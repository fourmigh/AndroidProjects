package org.caojun.yitang

import org.caojun.yitang.domain.Vehicle
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `Vehicle.of` 的词表与优先级。
 *
 * 这些是高德 `busline.type` 的原始中文值，属于协议数据，所以词表放在枚举里而不是 strings.xml。
 */
class VehicleTest {

    @Test
    fun `地铁与轨道都算地铁`() {
        assertEquals(Vehicle.METRO, Vehicle.of("地铁线路"))
        assertEquals(Vehicle.METRO, Vehicle.of("轨道交通2号线"))
        assertEquals(Vehicle.METRO, Vehicle.of("轨道1号线"))
    }

    @Test
    fun `无轨与有轨电车算电车而不是地铁`() {
        assertEquals(Vehicle.TRAM, Vehicle.of("无轨电车"))
        assertEquals(Vehicle.TRAM, Vehicle.of("有轨电车"))
    }

    @Test
    fun `快速公交优先于普通公交`() {
        assertEquals(Vehicle.BRT, Vehicle.of("快速公交系统"))
        assertEquals(Vehicle.BRT, Vehicle.of("BRT"))
        assertEquals(Vehicle.BUS, Vehicle.of("普通公交线路"))
    }

    @Test
    fun `客车归公交`() {
        assertEquals(Vehicle.BUS, Vehicle.of("长途客车"))
    }

    @Test
    fun `未命中归其他`() {
        assertEquals(Vehicle.OTHER, Vehicle.of("轮渡"))
        assertEquals(Vehicle.OTHER, Vehicle.of(""))
    }
}
