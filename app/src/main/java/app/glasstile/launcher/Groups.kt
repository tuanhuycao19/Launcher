package app.glasstile.launcher

import android.content.pm.ApplicationInfo
import org.json.JSONArray
import org.json.JSONObject

/** The user's changes to the list of groups: their order, new names, and groups of their own. */
data class GroupSetup(
    val order: List<String> = emptyList(),
    val labels: Map<String, String> = emptyMap(),
    val own: List<String> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().put("order", JSONArray(order)).put("labels", JSONObject(labels)).put("own", JSONArray(own))

    companion object {
        fun fromJson(o: JSONObject): GroupSetup {
            fun list(key: String) = o.getJSONArray(key).let { a -> (0 until a.length()).map(a::getString) }
            val labels = o.getJSONObject("labels")
            return GroupSetup(list("order"), labels.keys().asSequence().associateWith(labels::getString), list("own"))
        }

        fun newId() = "own:" + java.util.UUID.randomUUID()
    }
}

/** One heading on Start and the words that put an app under it. */
class Group(val id: String, val label: String, val words: List<String>)

/**
 * Sorts tiles into groups by the names of well-known apps in Vietnam. Words are matched whole and
 * without accents against the app's name, and failing that against its package name. The longest
 * match wins, so "zalopay" beats "zalo". [custom] replaces the words of a group by its id.
 */
class Groups(custom: Map<String, List<String>> = emptyMap(), val setup: GroupSetup = GroupSetup()) {
    /** Every group, the user's own included, in the order they appear on Start. */
    val all: List<Group> = run {
        val given = setup.own.map { Group(it, setup.labels[it].orEmpty(), custom[it].orEmpty()) } +
            ALL.map { Group(it.id, setup.labels[it.id] ?: it.label, custom[it.id] ?: it.words) }
        val place = setup.order.withIndex().associate { it.value to it.index }
        // New groups of one's own go first, groups that came with an update last.
        given.sortedBy { place[it.id] ?: if (it.id in setup.own) -1 else Int.MAX_VALUE }
    }

    fun labelOf(id: String) = all.firstOrNull { it.id == id }?.label
    fun isOwn(id: String) = id in setup.own

    /** The setup after the groups in [shown] were put in a new order; the hidden ones keep their places. */
    fun reordered(shown: List<String>): GroupSetup {
        val next = shown.iterator()
        return setup.copy(order = all.map { if (it.id in shown) next.next() else it.id })
    }

    private class Word(val text: String, val joined: String, val group: String)

    // The user's own groups come first here too, so that their words win a tie.
    private val words = all.sortedBy { !isOwn(it.id) }.flatMap { g ->
        g.words.map { clean(it) }.filter { it.isNotEmpty() }.map { Word(it, it.replace(" ", ""), g.id) }
    }.sortedByDescending { it.joined.length } // Stable: for equal lengths the earlier group wins.
    private val known = HashMap<String, String>()

    fun forget() = known.clear()

    /** The group of a tile: where it was put by hand, else worked out from what it shows. */
    fun of(tile: Tile, apps: Apps): String {
        tile.group?.let { g -> if (g == TOP || all.any { it.id == g }) return g }
        if (tile.isBuiltIn || tile.widgetId != null) return TOP
        if (tile.isFolder) {
            // Whatever most of its tiles are.
            return tile.children.groupingBy { of(it, apps) }.eachCount().filterKeys { it != TOP }.maxByOrNull { it.value }?.key ?: OTHER
        }
        return known[tile.key] ?: run {
            val app = if (tile.isShortcut) null else apps.find(tile.key)
            val pkg = ShortcutId.parse(tile)?.packageName ?: tile.key.substringBefore('/')
            val found = match(app?.label ?: tile.label, pkg) ?: byCategory(app?.info?.applicationInfo?.category) ?: OTHER
            if (apps.loaded) known[tile.key] = found
            found
        }
    }

    fun match(label: String, packageName: String): String? {
        val name = " " + clean(label) + " "
        words.firstOrNull { " ${it.text} " in name }?.let { return it.group }
        val parts = packageName.lowercase().split('.', '_').filter { it !in MAKERS }
        return words.firstOrNull { w -> w.joined.length >= 4 && parts.any { w.joined in it } }?.group
    }

    /** What the app's own maker says it is. Few do, so this comes last. */
    private fun byCategory(c: Int?): String? = when (c) {
        ApplicationInfo.CATEGORY_GAME -> "games"
        ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO -> "fun"
        ApplicationInfo.CATEGORY_IMAGE -> "photo"
        ApplicationInfo.CATEGORY_SOCIAL -> "social"
        ApplicationInfo.CATEGORY_NEWS -> "news"
        ApplicationInfo.CATEGORY_MAPS -> "travel"
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> "work"
        else -> null
    }

    companion object {
        /** Clock, widgets and the like: above the groups, without a heading. */
        const val TOP = "top"
        const val OTHER = "other"

        /** Parts of package names that say who made an app, not what it is. */
        private val MAKERS = setOf("google", "android", "apps", "microsoft", "samsung", "facebook", "miui", "xiaomi", "mi", "oppo", "vivo", "garena")

        private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
        fun clean(s: String) = AppInfo.fold(s).replace(NOT_WORD, " ").trim()

        fun parse(text: String) = text.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        private fun group(id: String, label: String, words: String) = Group(id, label, parse(words))

        /** In the order they appear on Start. */
        val ALL = listOf(
            group(
                "talk", "Liên lạc",
                "điện thoại, phone, dialer, danh bạ, contacts, người liên hệ, tin nhắn, messages, messaging, mms, " +
                    "zalo, messenger, orca, viber, telegram, whatsapp, line, wechat, skype, discord, signal, kakaotalk, " +
                    "google meet, facetime, truecaller",
            ),
            group(
                "social", "Mạng xã hội",
                "facebook, facebook lite, instagram, tiktok, tiktok lite, musically, threads, twitter, linkedin, lotus, gapo, " +
                    "reddit, pinterest, snapchat, locket, locket widget, tumblr, quora, bigo live, weibo, tinder, bumble, litmatch, " +
                    "facebook dating, meta business",
            ),
            group(
                "money", "Ngân hàng & ví",
                "vietcombank, vcb digibank, vcb, bidv, smartbanking, vietinbank, vietinbank ipay, ipay, agribank, agribank plus, " +
                    "techcombank, mb bank, mbbank, vpbank, vpbank neo, acb, acb one, sacombank, sacombank pay, tpbank, vib, myvib, " +
                    "shb, hdbank, ocb, ocb omni, msb, seabank, seamobile, lpbank, lienviet24h, eximbank, scb, nam a bank, ncb, abbank, " +
                    "bac a bank, pvcombank, vietbank, vietabank, kienlongbank, baoviet bank, saigonbank, pgbank, bvbank, coopbank, " +
                    "shinhan, woori, uob, hsbc, standard chartered, cake, cake by vpbank, timo, tnex, ubank, liobank, cimb, " +
                    "momo, momotransfer, zalopay, vnpay, viettel money, viettelpay, shopeepay, airpay, vnpt money, moca, payoo, smartpay, " +
                    "foxpay, google wallet, wallet, ngân hàng, banking, finhay, tcinvest, ssi iboard, iboard, vndirect, vps smartone, " +
                    "smartone, fmarket, infina, mbs, dnse, entrade, home credit, fe credit, sổ thu chi, misa money keeper, money lover, " +
                    "binance, onus, remitano",
            ),
            group(
                "shop", "Mua sắm",
                "shopee, lazada, tiki, tiktok shop, sendo, chợ tốt, chotot, bách hóa xanh, bachhoaxanh, điện máy xanh, dienmayxanh, " +
                    "thế giới di động, thegioididong, fpt shop, cellphones, winmart, vinid, vineco, guardian, hasaki, con cưng, concung, " +
                    "avakids, bibo mart, watsons, shein, temu, taobao, alibaba, aliexpress, 1688, amazon, ebay, pnj, lotte mart, lottemart, " +
                    "aeon, go bigc, coopmart, coop online, mega market, uniqlo, ikea, yody, canifa, routine, juno, fahasa, nguyễn kim, mua sắm",
            ),
            group(
                "food", "Ăn uống",
                "shopeefood, foody, deliverynow, befood, baemin, loship, highlands, highlands coffee, the coffee house, coffee house, " +
                    "phúc long, starbucks, katinat, trung nguyên, kfc, lotteria, jollibee, mcdonald, mcdonald s, burger king, pizza hut, " +
                    "domino s, domino, pizza 4p s, golden gate, the golden spoon, golden spoon, haidilao, cookpad, công thức nấu ăn, pasgo",
            ),
            group(
                "travel", "Di chuyển & du lịch",
                "grab, grabtaxi, be, xanh sm, xanhsm, gojek, gocar, tada, maxim, indrive, mai linh, vinasun, bản đồ, maps, google maps, " +
                    "vietmap, vietmap live, goong, here wego, waze, busmap, tìm buýt, vexere, futa, phương trang, vetc, epass, vov giao thông, " +
                    "traveloka, vietnam airlines, vietjet, vietjet air, bamboo airways, vietravel, pacific airlines, agoda, booking, " +
                    "booking com, airbnb, klook, trip com, mytour, ivivu, luxstay, tripadvisor, đường sắt, dsvn, " +
                    "ahamove, lalamove, giao hàng nhanh, ghn, giao hàng tiết kiệm, ghtk, viettel post, viettelpost, vnpost, j t express, " +
                    "vinfast, google earth",
            ),
            group(
                "fun", "Giải trí",
                "youtube, youtube music, netflix, spotify, zing mp3, mp3, nhaccuatui, nct, nhạc, music, fpt play, vieon, tv360, vtv go, vtvgo, " +
                    "vtvcab on, onplus, mytv, k plus, k, galaxy play, danet, clip tv, cgv, lotte cinema, bhd, beta cinemas, galaxy cinema, " +
                    "soundcloud, apple music, bilibili, iqiyi, wetv, viu, youku, twitch, disney, prime video, hbo, pops, video, trình phát video, " +
                    "radio, vlc, mx player, smule, karaoke, shazam",
            ),
            group(
                "news", "Tin tức & đọc",
                "vnexpress, tuổi trẻ, tuoitre, thanh niên, thanhnien, dân trí, dantri, zing news, znews, báo mới, baomoi, kenh14, 24h, " +
                    "cafef, cafebiz, vietnamnet, vtc news, vtc now, vtv news, tiền phong, lao động, người lao động, vietnamplus, genk, tinh tế, " +
                    "tinhte, google news, tin tức, bbc, voa, fonos, voiz fm, voiz, waka, kindle, play books, wattpad, medium, webtoon, comico, " +
                    "đọc truyện, truyện, kinh thánh, kinh phật",
            ),
            group(
                "work", "Công việc & học tập",
                "gmail, email, mail, outlook, yahoo mail, google drive, drive, docs, google docs, sheets, slides, word, excel, powerpoint, " +
                    "microsoft 365, office, wps office, onedrive, dropbox, teams, zoom, meet, slack, trello, notion, asana, jira, base, " +
                    "misa, amis, larksuite, lark, calendar, google calendar, keep, keep notes, ghi chú, notes, onenote, evernote, nhắc nhở, " +
                    "canva, adobe acrobat, camscanner, quét tài liệu, pdf, chatgpt, claude, gemini, copilot, perplexity, deepseek, grok, " +
                    "dịch, google dịch, translate, từ điển, tflat, laban, duolingo, elsa, elsa speak, cake english, monkey junior, vmonkey, " +
                    "tiếng anh, học tiếng anh, memrise, quizlet, google classroom, classroom, azota, olm, vuihoc, hocmai, shub classroom, " +
                    "vnedu, enetviet, k12online, smas, photomath, qanda, kahoot, coursera, udemy, topcv, vietnamworks, indeed, github",
            ),
            group(
                "life", "Dịch vụ công & đời sống",
                "vneid, vssid, dịch vụ công, dichvucong, etax mobile, etax, thuế, sổ sức khỏe điện tử, sổ sức khỏe, pc covid, cmc, " +
                    "youmed, medpro, bookingcare, hello doctor, long châu, nhà thuốc long châu, pharmacity, an khang, " +
                    "sức khỏe, health, google fit, strava, samsung health, mi fitness, zepp, huawei health, flo, " +
                    "evn, evnhcmc, evnhanoi, cskh evn, điện lực, cấp nước, my viettel, myviettel, my vnpt, myvnpt, my mobifone, mymobifone, " +
                    "mobifone, vietnamobile, wintel, itel, local, saymee, hi fpt, bảo hiểm, prudential, manulife, bảo việt, dai ichi, aia, " +
                    "manh nhà, batdongsan, nhà tốt, mi home, google home, smartthings, tuya, vinhomes, lịch âm, lịch việt, lịch vạn niên, tử vi",
            ),
            group(
                "photo", "Ảnh & quay phim",
                "máy ảnh, camera, ảnh, bộ sưu tập, thư viện, gallery, photos, google photos, capcut, snapseed, lightroom, photoshop, picsart, " +
                    "meitu, b612, ulike, soda, snow, foodie, vsco, faceapp, xingtu, remini, kinemaster, inshot, vllo, youcut, dazz cam, " +
                    "beautycam, canon, gopro, insta360",
            ),
            group(
                "games", "Trò chơi",
                "liên quân, liên quân mobile, garena, free fire, pubg, pubg mobile, tốc chiến, wild rift, đấu trường chân lý, tft, roblox, " +
                    "minecraft, play together, zingplay, zing play, mobile legends, genshin, genshin impact, honkai, honkai star rail, " +
                    "wuthering waves, fc mobile, fifa, efootball, dream league soccer, ngọc rồng, võ lâm, võ lâm truyền kỳ, thiên long, đột kích, " +
                    "crossfire, call of duty, among us, candy crush, subway surfers, temple run, plants vs zombies, clash of clans, " +
                    "clash royale, brawl stars, supercell, 8 ball pool, angry birds, gunny, avatar 2d, hay day, stardew valley, cờ tướng, cờ vua, " +
                    "tiến lên, sudoku, block blast, pokemon, steam, trò chơi, game, games, game space",
            ),
            group(
                "tools", "Công cụ & hệ thống",
                "cài đặt, settings, chrome, trình duyệt, browser, cốc cốc, coccoc, firefox, edge, opera, brave, samsung internet, google, " +
                    "tìm kiếm, play store, ch play, cửa hàng play, vending, getapps, galaxy store, app store, tệp, files, trình quản lý tệp, " +
                    "quản lý tệp, my files, đồng hồ, clock, máy tính, calculator, lịch, thời tiết, weather, accuweather, bảo mật, security, " +
                    "chủ đề, themes, hình nền, máy ghi âm, ghi âm, recorder, la bàn, compass, tải xuống, downloads, trợ lý, assistant, " +
                    "authenticator, quét mã, qr, teamviewer, ultraviewer, anydesk, 1 1 1 1, vpn, bkav, dọn dẹp, cleaner, phone master, " +
                    "mẹo, phản hồi, dịch vụ và phản hồi, điều khiển từ xa, mi remote, hộp cát, second space",
            ),
            group(OTHER, "Khác", ""),
        )
    }
}
