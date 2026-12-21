package com.example

import org.junit.Assert.*
import org.junit.Test

/**
 * Example local unit test, which will execute on the development machine (host).
 *
 * See [testing documentation](http://d.android.com/tools/testing).
 */
class ExampleUnitTest {
  @Test
  fun addition_isCorrect() {
    assertEquals(4, 2 + 2)
  }

  @Test
  fun testWmsParsing() {
    val xml = """<?xml version='1.0' encoding="UTF-8" standalone="no" ?>
<WMS_Capabilities version="1.3.0" xmlns="http://www.opengis.net/wms">
<Capability>
  <Layer queryable="1">
    <Name>CASTORE_WMS</Name>
    <Title>Progetto CASTORE</Title>
    <Layer queryable="0" opaque="1" cascaded="0">
        <Name>r_toscan_cst_inghirami</Name>
        <Title>Castore - Carta Geometrica della Toscana</Title>
    </Layer>
    <Layer queryable="0" opaque="0" cascaded="0">
        <Name>r_toscan_cst_fogli</Name>
        <Title>Castore - Fogli</Title>
    </Layer>
  </Layer>
</Capability>
</WMS_Capabilities>""".trimIndent()

    val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
    factory.isNamespaceAware = false
    val builder = factory.newDocumentBuilder()
    val doc = builder.parse(java.io.ByteArrayInputStream(xml.toByteArray()))
    val layerNodes = doc.getElementsByTagName("Layer")
    val layers = mutableListOf<Pair<String, String>>()
    for (i in 0 until layerNodes.length) {
      val node = layerNodes.item(i) as org.w3c.dom.Element
      var name = ""
      var title = ""
      val children = node.childNodes
      for (j in 0 until children.length) {
        val child = children.item(j)
        if (child.nodeType == org.w3c.dom.Node.ELEMENT_NODE) {
          val el = child as org.w3c.dom.Element
          if (el.tagName.equals("Name", ignoreCase = true)) {
            name = el.textContent.trim()
          } else if (el.tagName.equals("Title", ignoreCase = true)) {
            title = el.textContent.trim()
          }
        }
      }
      if (name.isNotBlank()) {
        layers.add(name to title.ifBlank { name })
      }
    }
    println("Parsed layers: " + layers)
    assertTrue("Should contain r_toscan_cst_fogli", layers.any { it.first == "r_toscan_cst_fogli" })
  }
}
