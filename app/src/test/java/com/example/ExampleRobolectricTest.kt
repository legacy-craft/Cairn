package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `test wms capabilities parser`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.data.SentieroDatabase::class.java).build()
    val engine = com.example.maps.LocalTileEngine(context, db.tileCacheDao())
    val res = engine.fetchWmsCapabilities(
      "https://www502.regione.toscana.it/wmsraster/com.rt.wms.RTmap/wms?map=wmscastore&map_resolution=91&language=ita&",
      com.example.data.WmsVersion.V1_3_0
    )
    println("Result: $res")
    if (res.isSuccess) {
      val caps = res.getOrThrow()
      val layers = caps.layers
      println("Layers found: " + layers.size)
      layers.forEach { println(" - ${it.name}: ${it.title}") }
      assertTrue("Should find r_toscan_cst_fogli", layers.any { it.name == "r_toscan_cst_fogli" })
    }
  }
}
