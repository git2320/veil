package app.veil.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class LocaleResourcesTest {
    @Test fun everySupportedLocaleHasTheSameResourcesAndFormatArguments() {
        val root = listOf(File("src/main/res"),File("app/src/main/res")).first { it.isDirectory }
        val format = Regex("(?<!%)%(\\d+)\\$([sdf])")
        fun read(folder: String): Map<String,Set<String>> = File(root,folder).listFiles()!!.filter { it.extension == "xml" }.flatMap { file ->
            val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val items = document.getElementsByTagName("string")
            (0 until items.length).mapNotNull { index ->
                val item = items.item(index) as org.w3c.dom.Element
                if (item.getAttribute("translatable") == "false") null else {
                    assertTrue("Empty ${item.getAttribute("name")} in $folder",item.textContent.trim().trim('"').isNotEmpty())
                    item.getAttribute("name") to format.findAll(item.textContent.replace("%%","")).map { it.value }.toSet()
                }
            }
        }.toMap()
        val base = read("values")
        assertFalse(base.isEmpty())
        for (folder in listOf("values-b+zh+Hans","values-b+zh+Hant","values-ja","values-ru","values-ko")) assertEquals(folder,base,read(folder))
    }
}
