package io.github.wumisc.safewalk

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 【5.7.19 报平安】把「我到了 + 位置」发到急救卡里的第一联系人。
 *
 * 和紧急求助（EmergencyAlertActivity）分得很清：
 *  · 求助是**你出事**，系统主动发，语气急，带急救卡信息；
 *  · 报平安是**你自己**点一下，内容只有「我到了、位置、时间」，不夹带病史。
 *
 * 发送方式与既有求助短信一致：授权了 SEND_SMS 就直接发；没授权就跳短信应用
 * 预填好内容，用户自己点发送 —— 绝不假装已发送。
 *
 * 所有判断都是纯函数（可单测），Activity 只负责取数与展示。
 */
object PeaceReport {

    /** 一条报平安最多带多少字符的地名：太长的街道地址念不出来也没人看 */
    const val MAX_ADDRESS_CHARS = 40

    /** 收信人：急救卡里标记 primary 的那位，没有标记就用第一个有号码的 */
    data class Target(val name: String, val phone: String)

    /** 纯函数（可单测）：挑收信人；号码为空视为没有 */
    @JvmStatic
    fun pickTarget(card: EmergencyCard): Target? {
        val usable = card.contacts.filter { it.phone.isNotBlank() }
        val primary = usable.firstOrNull { it.primary } ?: usable.firstOrNull()
        return primary?.let { Target(it.name.ifBlank { "紧急联系人" }, it.phone.trim()) }
    }

    /** 纯函数（可单测）：时间写成「11-29 09:12」，不写年份 —— 收信人看的是「刚刚」 */
    @JvmStatic
    fun timeText(ts: Long): String {
        val f = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        return f.format(Date(ts))
    }

    /**
     * 纯函数（可单测）：地名压成一行。
     *
     * 反编码/手填的地址常带逗号分段（「沈阳市,和平区」），短信里连着写更好念，
     * 所以按逗号切段、去空段、直接拼起来；顺带把多余空白压掉。
     */
    @JvmStatic
    fun tidyAddress(raw: String?): String {
        val s = (raw ?: "")
            .split(',', '，')
            .map { it.replace(Regex("\\s+"), "").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("")
        return if (s.length > MAX_ADDRESS_CHARS) s.substring(0, MAX_ADDRESS_CHARS) + "…" else s
    }

    /**
     * 纯函数（可单测）：短信正文。
     *
     * 有序、好念：先结论（我到了），再谁发的、什么时间、在哪。
     * 位置缺失（没授权定位 / 刚开机还没有定位）就整行不写，不留「位置：」空壳。
     */
    @JvmStatic
    fun message(userName: String, address: String, coord: String, ts: Long): String {
        val sb = StringBuilder("【报平安】我到了，一切正常。")
        if (userName.isNotBlank()) sb.append("\n").append(userName.trim())
        sb.append("\n时间：").append(timeText(ts))
        val place = tidyAddress(address)
        val c = coord.trim()
        val where = when {
            place.isNotEmpty() && c.isNotEmpty() -> "$place（$c）"
            place.isNotEmpty() -> place
            else -> c
        }
        if (where.isNotEmpty()) sb.append("\n位置：").append(where)
        return sb.toString()
    }

    /**
     * 本机最后一次已知坐标（GPS 优先，其次网络定位）。没权限或没有记录返回空串。
     *
     * 只看 lastKnown：报平安必须**立刻**有结果，不能等一轮定位；
     * 拿不到就老老实实只发「我到了」，不让用户以为发出去了却没带位置。
     */
    @JvmStatic
    fun lastCoordinate(ctx: Context): String {
        return try {
            if (Build.VERSION.SDK_INT >= 23
                && ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
            ) return ""
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val loc: Location? = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (loc == null) "" else String.format(Locale.US, "%.5f, %.5f", loc.latitude, loc.longitude)
        } catch (_: Throwable) {
            ""
        }
    }

    /** 反编码（阻塞，必须放后台线程）：坐标 → 「省市区街道」。失败返回空串。 */
    @JvmStatic
    fun addressOf(ctx: Context, coord: String): String {
        if (coord.isBlank()) return ""
        return try {
            val parts = coord.split(",")
            if (parts.size != 2) return ""
            val lat = parts[0].trim().toDouble()
            val lon = parts[1].trim().toDouble()
            val geocoder = Geocoder(ctx, Locale.getDefault())
            @Suppress("DEPRECATION")
            val list = geocoder.getFromLocation(lat, lon, 1)
            val a = list?.firstOrNull() ?: return ""
            // 拼装顺序：国家（非中国时才有意义）→ 省 → 市 → 区 → 街道
            val sb = StringBuilder()
            if (!a.countryName.isNullOrBlank() && a.countryCode?.equals("CN", true) != true) {
                sb.append(a.countryName)
            }
            val pieces = listOf(a.adminArea, a.locality, a.subLocality, a.thoroughfare)
                .filter { !it.isNullOrBlank() }
            for (p in pieces) {
                // 省市同名时（直辖市）不重复写两遍
                if (sb.isNotEmpty() && sb.toString().contains(p)) continue
                sb.append(p)
            }
            tidyAddress(sb.toString())
        } catch (_: Throwable) {
            ""
        }
    }

    /**
     * 发送一条报平安短信。
     *
     * @return true = 已交给短信服务（系统排队发）；false = 只跳到了短信应用（用户还要点发送）
     */
    @JvmStatic
    fun send(act: Activity, phone: String, msg: String): Boolean {
        if (phone.isBlank()) return false
        val granted = Build.VERSION.SDK_INT < 23
            || act.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            try {
                val sm = SmsManager.getDefault()
                val parts = sm.divideMessage(msg)
                if (parts != null && parts.size > 1) {
                    sm.sendMultipartTextMessage(phone, null, parts, null, null)
                } else {
                    sm.sendTextMessage(phone, null, msg, null, null)
                }
                return true
            } catch (t: Throwable) {
                DiagLog.log("[peace] 直接发送失败，改跳短信应用: ${t.javaClass.simpleName}")
            }
        }
        return try {
            act.startActivity(
                Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).putExtra("sms_body", msg)
            )
            false
        } catch (_: Throwable) {
            false
        }
    }
}
