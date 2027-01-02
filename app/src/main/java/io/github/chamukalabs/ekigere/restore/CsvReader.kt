package io.github.chamukalabs.ekigere.restore

/** Reads the CSV that the export writes: comma separated, quotes doubled, line breaks allowed inside quotes. */
internal fun csvRows(text: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            quoted && c == '"' && text.getOrNull(i + 1) == '"' -> {
                cell.append('"')
                i++
            }
            c == '"' -> quoted = !quoted
            quoted -> cell.append(c)
            c == ',' -> {
                row.add(cell.toString())
                cell.clear()
            }
            c == '\n' -> {
                row.add(cell.toString())
                cell.clear()
                rows.add(row)
                row = mutableListOf()
            }
            c != '\r' -> cell.append(c)
        }
        i++
    }
    require(!quoted && cell.isEmpty() && row.isEmpty()) { "The last line is cut off." }
    return rows
}
