package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.inference.OcrMarkdown
import io.github.jalam1001.lsb.inference.TablesFormulas
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** v0.5.1: Tables and formulas, read with DT-OCR-1.0 in Chat (the tester's drawings of Jan 2). */
class TablesFormulasTest {
    /** What DT-OCR wrote for the mixed test page on the emulator (run 53184726733, Jan 1), word for word. */
    private val page = "Club report for March\n\nIn March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to replace the old thermostat " +
        "with a digital one that sends a warning when the air drops below 8 degrees Celsius. The new unit was fitted on 15 March and has worked without trouble " +
        "since then.\n\n| Cost                  | Amount | Paid |\n|-----------------------|--------|------|\n| Heater repair       | 245.80 | Yes  |\n" +
        "| Thermostat           | 89.99  | Yes  |\n| Seedlings            | 50.00  | No   |\n\n\\[ \\bar{t} = \\frac{1}{n} \\sum_{i=1}^{n} t_i \\]\n\n" +
        "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade cloth for July. Anyone who wants to help can sign the sheet " +
        "at the front desk or write to the garden committee."

    @Test fun `the mixed page comes apart into text, one table and one formula`() {
        val b = OcrMarkdown.blocks(page)
        assertEquals(listOf("Para", "Para", "Table", "Formula", "Para"), b.map { it::class.simpleName })
        val t = b[2] as OcrMarkdown.Block.Table
        assertEquals(listOf("Cost", "Amount", "Paid"), t.header)
        assertEquals(listOf(listOf("Heater repair", "245.80", "Yes"), listOf("Thermostat", "89.99", "Yes"), listOf("Seedlings", "50.00", "No")), t.rows)
        assertEquals("\\bar{t} = \\frac{1}{n} \\sum_{i=1}^{n} t_i", (b[3] as OcrMarkdown.Block.Formula).latex)
        assertEquals(1 to 1, TablesFormulas.counts(page))
    }

    @Test fun `the viewer page escapes everything the model wrote and keeps formulas for KaTeX`() {
        val h = OcrMarkdown.toHtml("Total <script>alert(1)</script> & more\n\n\\[ a < b \\]\n\n| A | B |\n|---|---|\n| <img src=x onerror=y> | 12.50 |")
        assertFalse(h.contains("<script>")); assertFalse(h.contains("<img"))
        assertTrue(h.contains("&lt;script&gt;alert(1)&lt;/script&gt; &amp; more"))
        assertTrue(h.contains("<div class=\"f\">\\[a &lt; b\\]</div>"))
        assertTrue(h.contains("<td class=\"n\">12.50</td>"), h)
        assertTrue(h.contains("<th>A</th><th>B</th>"))
    }

    @Test fun `an HTML table and dollar-sign formulas are read too`() {
        val md = "<table><tr><th>Day</th><th>Time</th></tr><tr><td>Monday</td><td>7:00</td></tr><tr><td colspan=\"2\">Closed &amp; locked</td></tr></table>\n\n$$\nE = mc^2\n$$"
        val b = OcrMarkdown.blocks(md)
        val t = b[0] as OcrMarkdown.Block.Table
        assertEquals(listOf("Day", "Time"), t.header)
        assertEquals(listOf(listOf("Monday", "7:00"), listOf("Closed & locked", "")), t.rows)
        assertEquals("E = mc^2", (b[1] as OcrMarkdown.Block.Formula).latex)
        assertEquals(1 to 1, TablesFormulas.counts(md))
    }

    @Test fun `a pipe table without its outer pipes is a table too`() {
        // What DT-OCR wrote for the invoice page of the test PDF on the emulator (run 53238977830, Jan 2).
        val md = "Invoice 2024-117\n\nItem | Qty | Unit price | Total\n---|---|---|---\nHeater repair | 1 | 245.80 | 245.80\nTotal due | | | 486.59\n\nWatering schedule"
        val b = OcrMarkdown.blocks(md)
        assertEquals(listOf("Para", "Table", "Para"), b.map { it::class.simpleName })
        val t = b[1] as OcrMarkdown.Block.Table
        assertEquals(listOf("Item", "Qty", "Unit price", "Total"), t.header)
        assertEquals(listOf(listOf("Heater repair", "1", "245.80", "245.80"), listOf("Total due", "", "", "486.59")), t.rows)
    }

    @Test fun `headings and plain lines stay text, and no text gives no blocks`() {
        val b = OcrMarkdown.blocks("# Invoice 2024-117\nLine one\nline two\n\n| not a table")
        assertEquals(OcrMarkdown.Block.Heading(1, "Invoice 2024-117"), b[0])
        assertEquals(OcrMarkdown.Block.Para("Line one line two"), b[1])
        assertEquals(OcrMarkdown.Block.Para("| not a table"), b[2])
        assertTrue(OcrMarkdown.blocks("  \n\n").isEmpty())
        assertEquals(0 to 0, TablesFormulas.counts("Plain words only."))
    }

    @Test fun `the download is pinned to one commit with sizes and SHA-256, under the 4 GB limit`() {
        assertEquals(40, TablesFormulas.REV.length)
        assertEquals(2, TablesFormulas.files.size)
        for (f in TablesFormulas.files) {
            assertEquals(64, f.sha256.length); assertTrue(f.bytes > 100_000_000L)
            assertTrue(f.url.startsWith("https://huggingface.co/${TablesFormulas.REPO}/resolve/${TablesFormulas.REV}/"))
            assertEquals("Apache-2.0", f.license)
        }
        assertTrue(TablesFormulas.bytes < 4_000_000_000L)
        assertEquals("Extract the text in the image.", TablesFormulas.PROMPT)
    }
}
