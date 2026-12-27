package dev.taskgraph

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Parses declarative task graph specifications from JSON or compact line-oriented text format.
 */
object Parser {

    fun parseFile(path: Path): TaskGraph {
        val content = Files.readString(path, StandardCharsets.UTF_8)
        val fileName = path.fileName?.toString()?.lowercase().orEmpty()
        val trimmed = content.trimStart()
        return if (fileName.endsWith(".json") || trimmed.startsWith("{")) {
            parseJson(content)
        } else {
            parseText(content)
        }
    }

    fun parseJson(json: String): TaskGraph {
        val root = MiniJsonParser.parseObject(json)
        val name = (root["name"] as? String)?.trim().takeUnless { it.isNullOrEmpty() } ?: "task-graph"
        val rawTasks = root["tasks"]
            ?: throw IllegalArgumentException("Task graph JSON must contain a 'tasks' array.")
        if (rawTasks !is List<*>) {
            throw IllegalArgumentException("Field 'tasks' must be a JSON array.")
        }

        val tasks = mutableListOf<TaskSpec>()
        for ((index, rawItem) in rawTasks.withIndex()) {
            if (rawItem !is Map<*, *>) {
                throw IllegalArgumentException("Task at index $index must be a JSON object.")
            }
            val id = (rawItem["id"] as? String)?.trim()
                ?: throw IllegalArgumentException("Task at index $index is missing string field 'id'.")
            val cmd = (rawItem["cmd"] as? String)?.trim()
                ?: throw IllegalArgumentException("Task '$id' is missing string field 'cmd'.")

            val deps = parseStringList(rawItem["deps"], "deps", id)
            val tags = parseStringList(rawItem["tags"], "tags", id)
            val group = when (val rawGroup = rawItem["group"]) {
                null -> null
                is String -> rawGroup.trim().ifEmpty { null }
                else -> throw IllegalArgumentException("Task '$id' field 'group' must be a string or null.")
            }

            val estimated = when (val rawEst = rawItem["estimatedSeconds"]) {
                null -> 0.0
                is Number -> rawEst.toDouble()
                else -> throw IllegalArgumentException("Task '$id' field 'estimatedSeconds' must be a number.")
            }
            if (!estimated.isFinite() || estimated < 0.0) {
                throw IllegalArgumentException("Task '$id' field 'estimatedSeconds' must be a non-negative finite number.")
            }

            tasks.add(
                TaskSpec(
                    id = id,
                    cmd = cmd,
                    deps = deps,
                    estimatedSeconds = estimated,
                    group = group,
                    tags = tags
                )
            )
        }
        return TaskGraph(name = name, tasks = tasks)
    }

    /**
     * Parses a compact text format:
     * ```
     * name: my-pipeline
     * build est=12.5 group=compile tags=ci,fast : ./gradlew compileKotlin
     * test deps=build est=8.0 group=verify : ./gradlew test
     * ```
     */
    fun parseText(text: String): TaskGraph {
        var name = "task-graph"
        val tasks = mutableListOf<TaskSpec>()
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')

        for ((idx, rawLine) in lines.withIndex()) {
            val lineNo = idx + 1
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) {
                continue
            }
            if (line.startsWith("name:", ignoreCase = true)) {
                val parsedName = line.substringAfter(':').trim()
                if (parsedName.isEmpty()) {
                    throw IllegalArgumentException("Line $lineNo: 'name:' value must not be empty.")
                }
                name = parsedName
                continue
            }

            val colonIndex = line.indexOf(':')
            if (colonIndex <= 0) {
                throw IllegalArgumentException("Line $lineNo: expected '<id> [options] : <command>'.")
            }
            val header = line.substring(0, colonIndex).trim()
            val cmd = line.substring(colonIndex + 1).trim()
            if (cmd.isEmpty()) {
                throw IllegalArgumentException("Line $lineNo: command after ':' must not be empty.")
            }

            val tokens = header.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) {
                throw IllegalArgumentException("Line $lineNo: missing task id before ':'.")
            }
            val id = tokens[0]
            var deps = emptyList<String>()
            var tags = emptyList<String>()
            var group: String? = null
            var estimated = 0.0

            for (token in tokens.drop(1)) {
                val eq = token.indexOf('=')
                if (eq <= 0) {
                    throw IllegalArgumentException("Line $lineNo: invalid task option '$token' (expected key=value).")
                }
                val key = token.substring(0, eq).lowercase()
                val value = token.substring(eq + 1).trim()
                when (key) {
                    "deps" -> deps = splitCsv(value)
                    "tags" -> tags = splitCsv(value)
                    "group" -> group = value.ifEmpty { null }
                    "est", "estimatedseconds" -> {
                        val parsed = value.toDoubleOrNull()
                            ?: throw IllegalArgumentException("Line $lineNo: invalid numeric value for '$key': '$value'.")
                        if (!parsed.isFinite() || parsed < 0.0) {
                            throw IllegalArgumentException("Line $lineNo: '$key' must be non-negative.")
                        }
                        estimated = parsed
                    }
                    else -> throw IllegalArgumentException("Line $lineNo: unknown task option '$key'.")
                }
            }

            tasks.add(
                TaskSpec(
                    id = id,
                    cmd = cmd,
                    deps = deps,
                    estimatedSeconds = estimated,
                    group = group,
                    tags = tags
                )
            )
        }
        return TaskGraph(name = name, tasks = tasks)
    }

    private fun parseStringList(raw: Any?, field: String, taskId: String): List<String> {
        if (raw == null) return emptyList()
        if (raw !is List<*>) {
            throw IllegalArgumentException("Task '$taskId' field '$field' must be an array of strings.")
        }
        return raw.mapIndexed { idx, item ->
            if (item !is String) {
                throw IllegalArgumentException("Task '$taskId' field '$field'[$idx] must be a string.")
            }
            item.trim()
        }.filter { it.isNotEmpty() }
    }

    private fun splitCsv(value: String): List<String> {
        if (value.isBlank()) return emptyList()
        return value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }
}

/**
 * Minimal strict recursive-descent JSON parser with zero external dependencies.
 */
internal class MiniJsonParser private constructor(private val input: String) {
    private var pos = 0

    companion object {
        fun parse(json: String): Any? {
            val parser = MiniJsonParser(json)
            parser.skipWhitespace()
            val value = parser.parseValue()
            parser.skipWhitespace()
            if (parser.pos != parser.input.length) {
                throw IllegalArgumentException("Unexpected trailing JSON content at index ${parser.pos}.")
            }
            return value
        }

        @Suppress("UNCHECKED_CAST")
        fun parseObject(json: String): Map<String, Any?> {
            val parsed = parse(json)
            if (parsed !is Map<*, *>) {
                throw IllegalArgumentException("Expected top-level JSON object.")
            }
            return parsed as Map<String, Any?>
        }
    }

    private fun parseValue(): Any? {
        skipWhitespace()
        if (pos >= input.length) {
            throw IllegalArgumentException("Unexpected end of JSON input.")
        }
        return when (val ch = input[pos]) {
            '{' -> parseMap()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> parseLiteral("true", true)
            'f' -> parseLiteral("false", false)
            'n' -> parseLiteral("null", null)
            '-', in '0'..'9' -> parseNumber()
            else -> throw IllegalArgumentException("Unexpected character '$ch' at index $pos.")
        }
    }

    private fun parseMap(): Map<String, Any?> {
        expect('{')
        val map = LinkedHashMap<String, Any?>()
        skipWhitespace()
        if (peek('}')) {
            pos++
            return map
        }
        while (true) {
            skipWhitespace()
            val key = parseString()
            skipWhitespace()
            expect(':')
            val value = parseValue()
            map[key] = value
            skipWhitespace()
            if (peek('}')) {
                pos++
                return map
            }
            expect(',')
        }
    }

    private fun parseArray(): List<Any?> {
        expect('[')
        val list = ArrayList<Any?>()
        skipWhitespace()
        if (peek(']')) {
            pos++
            return list
        }
        while (true) {
            list.add(parseValue())
            skipWhitespace()
            if (peek(']')) {
                pos++
                return list
            }
            expect(',')
        }
    }

    private fun parseString(): String {
        expect('"')
        val sb = StringBuilder()
        while (pos < input.length) {
            val ch = input[pos++]
            if (ch == '"') {
                return sb.toString()
            }
            if (ch == '\\') {
                if (pos >= input.length) {
                    throw IllegalArgumentException("Unterminated escape sequence in JSON string.")
                }
                when (val esc = input[pos++]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        if (pos + 4 > input.length) {
                            throw IllegalArgumentException("Incomplete unicode escape at index $pos.")
                        }
                        val hex = input.substring(pos, pos + 4)
                        pos += 4
                        val codePoint = hex.toIntOrNull(16)
                            ?: throw IllegalArgumentException("Invalid unicode escape: \\u$hex")
                        sb.append(codePoint.toChar())
                    }
                    else -> throw IllegalArgumentException("Invalid JSON escape sequence: \\$esc")
                }
            } else if (ch < ' ') {
                throw IllegalArgumentException("Unescaped control character in JSON string at index ${pos - 1}.")
            } else {
                sb.append(ch)
            }
        }
        throw IllegalArgumentException("Unterminated JSON string.")
    }

    private fun parseNumber(): Number {
        val start = pos
        if (peek('-')) pos++
        if (pos >= input.length) throw IllegalArgumentException("Invalid JSON number at index $start.")
        if (peek('0')) {
            pos++
        } else if (input[pos] in '0'..'9') {
            while (pos < input.length && input[pos] in '0'..'9') pos++
        } else {
            throw IllegalArgumentException("Invalid JSON number at index $start.")
        }
        var isFloat = false
        if (pos < input.length && input[pos] == '.') {
            isFloat = true
            pos++
            if (pos >= input.length || input[pos] !in '0'..'9') {
                throw IllegalArgumentException("Invalid fraction in JSON number at index $start.")
            }
            while (pos < input.length && input[pos] in '0'..'9') pos++
        }
        if (pos < input.length && (input[pos] == 'e' || input[pos] == 'E')) {
            isFloat = true
            pos++
            if (pos < input.length && (input[pos] == '+' || input[pos] == '-')) pos++
            if (pos >= input.length || input[pos] !in '0'..'9') {
                throw IllegalArgumentException("Invalid exponent in JSON number at index $start.")
            }
            while (pos < input.length && input[pos] in '0'..'9') pos++
        }
        val raw = input.substring(start, pos)
        return if (isFloat) raw.toDouble() else raw.toLong()
    }

    private fun parseLiteral(literal: String, value: Any?): Any? {
        if (input.startsWith(literal, pos)) {
            pos += literal.length
            return value
        }
        throw IllegalArgumentException("Expected '$literal' at index $pos.")
    }

    private fun expect(expected: Char) {
        if (pos >= input.length || input[pos] != expected) {
            throw IllegalArgumentException("Expected '$expected' at index $pos.")
        }
        pos++
    }

    private fun peek(c: Char): Boolean = pos < input.length && input[pos] == c

    private fun skipWhitespace() {
        while (pos < input.length) {
            when (input[pos]) {
                ' ', '\t', '\n', '\r' -> pos++
                else -> return
            }
        }
    }
}
