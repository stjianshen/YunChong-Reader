package com.yunchong.reader.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * 用 DeepSeek（OpenAI 兼容接口）推断目录规则。
 *
 * 输入：一行「章节标题样例」+ 少量上下文行；输出：一个行首正则。
 * 只在用户主动点击时调用，会把**这几行样例文本**发到远端接口。
 */
object AiTocInfer {

    private const val TAG = "AiTocInfer"
    private const val ENDPOINT = "https://api.deepseek.com/chat/completions"

    private val SYSTEM_PROMPT = """
你是中文小说目录识别助手。用户会给出一行「章节标题」样例，以及几行上下文。
你的任务是给出一个能在**行首**命中小说里同类章节标题的正则表达式。

要求：
1. 只输出一个正则表达式，不要解释，不要多余文字。
2. 用反引号或代码块包裹也可以，但内容只能是正则本身。
3. 正则必须能**命中用户给出的每一行样例**；同时不要命中正文句子。
4. 正则要足够宽松以覆盖同类标题（如 第1章 / 第十二章 / 第一百章 都要命中）。
5. 适配 Kotlin/Java 的正则语法，不要使用 \p{Han} 这类可能不被支持的特性。
6. 只匹配「章节标题开头」的部分即可，不需要匹配完整标题文字。
""".trimIndent()

    data class Result(val pattern: String, val raw: String)

    suspend fun infer(
        apiKey: String,
        model: String,
        examples: List<String>,
        contextLines: List<String>
    ): Result = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
                put("model", model)
                put("temperature", 0.0)
                put("max_tokens", 200)
                put(
                    "messages",
                    JSONArray().apply {
                        put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
                        put(
                            JSONObject().put("role", "user").put(
                                "content",
                                buildString {
                                    append("章节标题样例（共 ")
                                    append(examples.size)
                                    append(" 行，每一行都必须能命中）：\n")
                                    examples.forEach { append(it).append('\n') }
                                    if (contextLines.isNotEmpty()) {
                                        append("\n上下文片段（正文，不应命中）：\n")
                                        contextLines.take(12).forEach { append(it).append('\n') }
                                    }
                                    append("\n请输出一条能命中全部样例、又不命中正文的正则。")
                                }
                            )
                        )
                    }
                )
            }

            val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 60_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }

            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use(BufferedReader::readText).orEmpty()

            if (code !in 200..299) {
                error("HTTP $code：${text.take(200)}")
            }

            val content = JSONObject(text)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")

            val pattern = extractPattern(content)
                ?: error("模型没有给出正则：${content.take(120)}")
            Result(pattern, content)
        }

    /** 从模型输出里抠出正则：去掉代码块、反引号、前后引号与解释文字。 */
    private fun extractPattern(content: String): String? {
        var text = content.trim()
        // 去掉 ``` 代码块
        val fence = Regex("```[a-zA-Z]*\\s*([\\s\\S]*?)```").find(text)
        if (fence != null) text = fence.groupValues[1].trim()
        // 去掉行内反引号
        text = text.replace("`", "").trim()
        // 取第一行非空内容
        text = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        // 去掉可能的引号
        text = text.trim('"', '\'', '：', ':')
        return text.ifBlank { null }
    }
}
