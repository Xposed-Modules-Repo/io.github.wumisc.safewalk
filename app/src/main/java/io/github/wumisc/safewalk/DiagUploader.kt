package io.github.wumisc.safewalk

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 【诊断日志上报】关于页手动触发的诊断日志上行通道。
 *
 * ## 设计红线（合规）
 * 1. **默认关闭、显式同意**：未在弹窗里点过「同意并上传」（[SafeWalkPrefKey.logUploadConsented]
 *    = false）时，[upload] 直接不发任何请求。同意可在关于页撤回。
 * 2. **数据最小化**：只带机型 / 系统 / UI / 应用版本等排障必需的环境字段，外加 diag 日志尾部；
 *    **不带**精确位置、联系人、手机号、急救卡内容（医疗字段落盘时已由 EmergencyDiag 脱敏）。
 * 3. **本地先脱敏**：上报前 [redact] 再跑一遍正则兜底，抹掉手机号 / MAC / 坐标 / IMEI 等残留。
 * 4. **失败静默降级**：网络不可用 / 服务报错只记一条本地诊断日志，不阻塞主功能、不弹错误打扰；
 *    用户手动点的入口才给一句结果 Toast。
 *
 * ## 网络栈
 * 沿用项目既有原生 [HttpURLConnection]，不引入 OkHttp 等新依赖（包体裁剪）。
 * 联网只发生在 App 进程；Hook（SystemUI）进程不参与上报。
 *
 * ## 端点与令牌
 * [ENDPOINT_URL] 指向自建 Cloudflare Pages 后端；令牌写在客户端只能挡「随手写个请求打接口」，
 * 挡不住反编译，与既有广播令牌同一口径。若令牌泄露，在后端轮换 `UPLOAD_TOKEN` Secret 后同步本处。
 */
object DiagUploader {

    /** Cloudflare Pages 上报接口地址。 */
    private const val ENDPOINT_URL = "https://safewalk-diag.pages.dev/api/diag/upload"
    /** 接口 Bearer 令牌（与后端 Pages Secret `UPLOAD_TOKEN` 一致）。 */
    private const val UPLOAD_TOKEN = "1c2bfe3bcf5a5b02d1a19b37c9a213327d0286b95d0d8fee"

    /**
     * 【5.7.24-lx103】超时放宽到 15s / 25s。
     *
     * 旧值 8s 是国内移动网络到 `*.pages.dev` 的现实耗时区间：握手 + TLS + 上传
     * 40~60KB 日志，弱网/晚高峰经常刚好卡在 8 秒，表现就是
     * `[upload] 上报异常: SocketTimeoutException timeout`，但服务端其实完全正常
     * （同一时刻从服务器侧 curl 该接口 1.9 秒返回 200）。
     */
    private const val CONNECT_TIMEOUT = 15_000
    private const val READ_TIMEOUT = 25_000
    private const val TAIL_LINES = 400
    private const val MAX_LOG_CHARS = 60_000
    /** 单次手动上报内的重试次数（不含首发）与退避基数 */
    private const val RETRY_TIMES = 2
    private const val RETRY_BACKOFF_MS = 2_500L

    private const val PREFS_NAME = "safewalk_xsp"
    /** 上次「成功」上报的时间戳键；失败不写，避免网络抖动后罚站十分钟。 */
    private const val KEY_LAST_OK_TS = "diag_upload_last_ok_ts"
    /** 服务端返回的短码（log_hash 前 8 位），用户反馈时报这个码即可对上号。 */
    private const val KEY_LAST_CODE = "diag_upload_last_code"
    /** 失败待重传的整包文件（应用私有目录，不含任何额外数据） */
    private const val PENDING_FILE = "diag-pending.json"

    /** 同一进程内的并发闸：连点两次不会真的发两个请求。 */
    private val inFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 上报结果回调，回调发生在主线程。 */
    interface Callback {
        fun onResult(ok: Boolean, message: String)
    }

    /** 端点是否已部署配置好；未配置时入口不应发起请求。 */
    @JvmStatic
    fun isConfigured(): Boolean =
        !ENDPOINT_URL.contains("CHANGE_ME") && !UPLOAD_TOKEN.contains("CHANGE_ME")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @JvmStatic
    fun hasConsented(ctx: Context): Boolean = SafePrefs.getBool(
        prefs(ctx), SafeWalkPrefKey.logUploadConsented, false
    )

    @JvmStatic
    fun setConsented(ctx: Context, consented: Boolean) {
        prefs(ctx).edit().putBoolean(SafeWalkPrefKey.logUploadConsented, consented).apply()
    }

    /**
     * 触发一次手动上报。在后台线程发请求，结果经主线程 [Callback] 回传。
     * 未同意 / 未配置 / 冷却中 / 异常都不会崩，失败信息落到本地诊断日志。
     *
     * 三道前置闸（缺一道都能被连点打穿，见 [UploadCooldown] 的注释）：
     * 1. 未同意 → 不发请求（同意只在弹窗里写，撤回即生效）；
     * 2. 同进程已有请求在飞 → 直接拒绝，不排队；
     * 3. 同机 10 分钟内已成功上报过 → 拒绝，并告诉用户还要等几分钟。
     */
    @JvmStatic
    fun upload(ctx: Context, note: String?, cb: Callback?) {
        val app = ctx.applicationContext
        if (!hasConsented(app)) {
            cb?.onResult(false, "尚未同意上传诊断日志")
            return
        }
        if (!inFlight.compareAndSet(false, true)) {
            cb?.onResult(false, "正在上传中，请稍候")
            return
        }
        val now = System.currentTimeMillis()
        val lastOk = prefs(app).getLong(KEY_LAST_OK_TS, 0L)
        if (!UploadCooldown.shouldAllow(lastOk, now)) {
            inFlight.set(false)
            val mins = UploadCooldown.remainingMinutes(lastOk, now)
            cb?.onResult(false, "刚上传过，请 ${mins} 分钟后再试")
            return
        }
        Thread {
            val result = try {
                uploadWithRetry(app, note)
            } catch (t: Throwable) {
                DiagLog.log("[upload] 上报异常: ${t.javaClass.simpleName} ${t.message}")
                false to "网络不可用，日志仍保存在本地（已排队，联网后自动重传）"
            }
            if (result.first) {
                prefs(app).edit().putLong(KEY_LAST_OK_TS, System.currentTimeMillis()).apply()
            }
            inFlight.set(false)
            Handler(Looper.getMainLooper()).post { cb?.onResult(result.first, result.second) }
        }.start()
    }

    /**
     * 【5.7.24-lx103】带重试与离线排队的上报。
     *
     * 失败分两类，处理不同：
     * · **可重试**（连不上 / 超时 / 5xx / 429）：先原地退避重试 2 次，仍失败就把
     *   整包写进 `filesDir/diag-pending.json`，等下次联网/下次启动再由
     *   [flushPendingAsync] 补传；
     * · **不可重试**（401 / 400 / 413）：令牌或包体问题，重试无意义，直接报错。
     */
    private fun uploadWithRetry(ctx: Context, note: String?): Pair<Boolean, String> {
        if (!isConfigured()) return false to "上报服务暂未配置"

        val body = buildBody(ctx, note)
        var lastCause = ""
        var lastCode = 0
        var retryable = true
        for (attempt in 0..RETRY_TIMES) {
            if (attempt > 0) {
                try {
                    Thread.sleep(RETRY_BACKOFF_MS * attempt)
                } catch (_: InterruptedException) {
                }
                DiagLog.log("[upload] 第 ${attempt + 1} 次尝试（上次：$lastCause）")
            }
            val outcome = postOnce(body)
            when (outcome) {
                is Outcome.Ok -> {
                    clearPending(ctx)
                    DiagLog.log("[upload] 诊断日志已上报（${Build.MANUFACTURER} ${Build.MODEL}，尝试 ${attempt + 1} 次）")
                    val short = outcome.code
                    return if (short.isNotEmpty()) {
                        saveLastCode(ctx, short)
                        true to "已上传，短码 $short（反馈时报这个码即可）"
                    } else {
                        true to "诊断日志已上传，感谢反馈"
                    }
                }
                is Outcome.HttpError -> {
                    lastCode = outcome.code
                    lastCause = "HTTP ${outcome.code}"
                    retryable = outcome.code >= 500 || outcome.code == 408 || outcome.code == 429
                    DiagLog.log("[upload] 上报 HTTP ${outcome.code}（第 ${attempt + 1} 次）")
                }
                is Outcome.NetError -> {
                    lastCause = "${outcome.cause.javaClass.simpleName}: ${outcome.cause.message}"
                    retryable = true
                    DiagLog.log("[upload] 上报异常（第 ${attempt + 1} 次）: $lastCause")
                }
            }
            if (!retryable) break
        }
        queuePending(ctx, body, lastCause)
        val hint = when {
            lastCode == 401 -> "上传失败（令牌失效），请更新 APK 或联系作者"
            lastCode in 400..499 && lastCode != 408 && lastCode != 429 ->
                "上传失败（HTTP $lastCode），日志仍保存在本地"
            else -> "网络没连上上报服务器（$lastCause），日志已排队，联网后会重传"
        }
        return false to hint
    }

    /** 一次 POST。成功返回服务端短码（可能为空）；失败区分网络异常与 HTTP 错误。 */
    private fun postOnce(body: ByteArray): Outcome {
        val c = try {
            (URL(ENDPOINT_URL).openConnection() as HttpURLConnection)
        } catch (t: Throwable) {
            return Outcome.NetError(t)
        }
        var code = 0
        return try {
            c.connectTimeout = CONNECT_TIMEOUT
            c.readTimeout = READ_TIMEOUT
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("Authorization", "Bearer $UPLOAD_TOKEN")
            c.setRequestProperty("User-Agent", "SafeWalk/${BuildConfig.VERSION_NAME}")
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            code = c.responseCode
            if (code in 200..299) Outcome.Ok(readCodeQuietly(c)) else Outcome.HttpError(code)
        } catch (t: Throwable) {
            if (code in 200..299) Outcome.Ok("")   // 已落库但读响应失败，不算失败
            else Outcome.NetError(t)
        } finally {
            try { c.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun readCodeQuietly(c: HttpURLConnection): String = try {
        val text = c.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
        JSONObject(text).optString("code", "")
    } catch (_: Throwable) {
        ""
    }

    /** 上报结果（内部用，避免用 null 混着表达两种失败） */
    private sealed class Outcome {
        class Ok(val code: String) : Outcome()
        class HttpError(val code: Int) : Outcome()
        class NetError(val cause: Throwable) : Outcome()
    }

    private fun buildBody(ctx: Context, note: String?): ByteArray {
        val env = buildEnv()
        val raw = DiagLog.tail(TAIL_LINES)
        val logText = redact(raw)
        val payload = JSONObject().apply {
            put("device", JSONObject(env))
            put("app", JSONObject().apply {
                put("versionName", BuildConfig.VERSION_NAME)
                put("versionCode", BuildConfig.VERSION_CODE)
                put("package", ctx.packageName)
            })
            put("note", note?.trim().orEmpty())
            put("ts", System.currentTimeMillis())
            put("log", if (logText.length > MAX_LOG_CHARS) {
                logText.substring(logText.length - MAX_LOG_CHARS)
            } else {
                logText
            })
        }
        return payload.toString().toByteArray(Charsets.UTF_8)
    }

    private fun pendingFile(ctx: Context) = java.io.File(ctx.filesDir, PENDING_FILE)

    private fun queuePending(ctx: Context, body: ByteArray, cause: String) {
        try {
            pendingFile(ctx).writeBytes(body)
            DiagLog.log("[upload] 已排队待重传（$cause，${body.size / 1024}KB）")
        } catch (t: Throwable) {
            DiagLog.log("[upload] 排队失败: ${t.message}")
        }
    }

    private fun clearPending(ctx: Context) {
        try {
            val f = pendingFile(ctx)
            if (f.exists()) f.delete()
        } catch (_: Throwable) {
        }
    }

    /**
     * 补传上次失败的包。App 启动时在后台调一次即可：不弹 Toast、不抢用户操作，
     * 成功失败都只落一行日志。未同意上传 / 无待传包 / 冷却中都是空操作。
     */
    @JvmStatic
    fun flushPendingAsync(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        if (!hasConsented(app)) return
        val f = pendingFile(app)
        if (!f.exists()) return
        // 补传同样受 10 分钟成功冷却约束：手动上传成功后若紧接着进首页触发补传，
        // 旧的失败包不应绕过额度闸再打一次接口。
        if (!UploadCooldown.shouldAllow(
                prefs(app).getLong(KEY_LAST_OK_TS, 0L), System.currentTimeMillis()
            )
        ) return
        if (!inFlight.compareAndSet(false, true)) return
        Thread {
            try {
                val body = try { f.readBytes() } catch (_: Throwable) { return@Thread }
                var ok = false
                for (attempt in 0..RETRY_TIMES) {
                    if (attempt > 0) {
                        try { Thread.sleep(RETRY_BACKOFF_MS * attempt) } catch (_: InterruptedException) {}
                    }
                    when (val outcome = postOnce(body)) {
                        is Outcome.Ok -> {
                            ok = true
                            clearPending(app)
                            prefs(app).edit()
                                .putLong(KEY_LAST_OK_TS, System.currentTimeMillis())
                                .apply()
                            if (outcome.code.isNotEmpty()) saveLastCode(app, outcome.code)
                            DiagLog.log("[upload] 待传日志补传成功（${body.size / 1024}KB，第 ${attempt + 1} 次）")
                        }
                        is Outcome.HttpError -> {
                            DiagLog.log("[upload] 待传日志补传 HTTP ${outcome.code}")
                            if (outcome.code in 400..499 && outcome.code != 408 && outcome.code != 429) {
                                clearPending(app)   // 包体/令牌问题，留着也传不上去
                            }
                        }
                        is Outcome.NetError -> {
                            DiagLog.log("[upload] 待传日志补传异常: ${outcome.cause.javaClass.simpleName}")
                        }
                    }
                    if (ok) break
                }
            } finally {
                inFlight.set(false)
            }
        }.start()
    }

    private fun saveLastCode(ctx: Context, code: String) {
        prefs(ctx).edit().putString(KEY_LAST_CODE, code).apply()
    }

    /** 上一次上传拿到的短码（没传过就是空串），给「关于」页副标显示。 */
    @JvmStatic
    fun lastCode(ctx: Context): String = prefs(ctx).getString(KEY_LAST_CODE, "").orEmpty()

    private fun buildEnv(): Map<String, String> {
        val rom = try {
            RomDetector.detectFromBuild().displayName
        } catch (_: Throwable) {
            "未知"
        }
        return mapOf(
            "manufacturer" to Build.MANUFACTURER,
            "model" to Build.MODEL,
            "device" to Build.DEVICE,
            "product" to Build.PRODUCT,
            "release" to Build.VERSION.RELEASE.orEmpty(),
            "sdk" to Build.VERSION.SDK_INT.toString(),
            "ui" to rom
        )
    }

    /**
     * 上报前的本地兜底脱敏。纯字符串变换、不碰系统 API，便于单测钉死。
     *
     * 注意：医疗急救字段在落盘时已经过 EmergencyDiag 钩子脱敏成 `***(len=N)`，
     * 这里只正则兜底手机号 / MAC(BSSID) / 经纬度 / IMEI 等可能残留在诊断行里的标识。
     */
    @JvmStatic
    fun redact(text: String): String {
        if (text.isEmpty()) return text
        var out = text
        // 手机号：1 开头 11 位；前后不能再接数字，避免在毫秒时间戳 / IMEI 等长数字串中段误命中
        out = Regex("(?<!\\d)1[3-9]\\d{9}(?!\\d)").replace(out, "***(手机号)")
        // MAC / BSSID：冒号或连分分隔的 6 段十六进制
        out = Regex("(?i)(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}").replace(out, "***(MAC)")
        // IMEI：15 位纯数字
        out = Regex("\\b\\d{15}\\b").replace(out, "***(IMEI)")
        // 经纬度：关键词后跟一个小数坐标
        out = Regex(
            "(?i)(lat|lng|lon|latitude|longitude|纬度|经度|坐标|location)\\s*[=:：]?\\s*-?\\d{1,3}\\.\\d+"
        ).replace(out, "$1=***(坐标)")
        return out
    }
}
