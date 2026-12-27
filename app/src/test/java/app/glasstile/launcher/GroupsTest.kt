package app.glasstile.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupsTest {
    private val groups = Groups()
    private fun check(group: String?, label: String, pkg: String = "com.unknown.app") =
        assertEquals("$label / $pkg", group, groups.match(label, pkg))

    @Test
    fun wellKnownApps() {
        check("talk", "Zalo", "com.zing.zalo")
        check("money", "Zalopay", "vn.com.vng.zalopay")
        check("talk", "Messenger", "com.facebook.orca")
        check("social", "Facebook", "com.facebook.katana")
        check("social", "TikTok", "com.ss.android.ugc.trill")
        check("money", "MoMo", "com.mservice.momotransfer")
        check("money", "VCB Digibank", "com.VCB")
        check("money", "BIDV SmartBanking", "com.vnpay.bidv")
        check("money", "MB Bank", "com.mbmobile")
        check("money", "MyVIB", "com.vib.myvib2")
        check("money", "Agribank Plus", "com.vnpay.Agribank3g")
        check("shop", "Shopee", "com.shopee.vn")
        check("food", "ShopeeFood", "com.deliverynow")
        check("shop", "Bách hóa XANH", "com.bachhoaxanh")
        check("travel", "Grab", "com.grabtaxi.passenger")
        check("travel", "be", "xyz.be.customer")
        check("travel", "Xanh SM", "com.gsm.customer")
        check("fun", "Zing MP3", "com.zing.mp3")
        check("fun", "YouTube", "com.google.android.youtube")
        check("fun", "FPT Play", "com.fplay.activity")
        check("news", "VnExpress", "fpt.vnexpress.net")
        check("work", "Gmail", "com.google.android.gm")
        check("life", "VNeID", "com.vnid")
        check("life", "VssID", "com.bhxhapp")
        check("life", "My Viettel", "com.vttm.vietteldiscovery")
        check("photo", "CapCut", "com.lemon.lvoverseas")
        check("games", "Garena Liên Quân Mobile", "com.garena.game.kgvn")
        check("games", "Free Fire", "com.dts.freefireth")
        check("tools", "Cửa hàng Play", "com.android.vending")
        check("tools", "Cốc Cốc", "com.coccoc.trinhduyet")
    }

    @Test
    fun wordsMatchWholeAndTheLongestWins() {
        check("work", "Học tiếng Anh", "vn.hoc.app") // Not a photo app, though "ảnh" folds to "anh".
        check(null, "Bento", "com.bento.app") // Not "be".
        check(null, "Ứng dụng lạ", "com.la.app")
    }

    @Test
    fun ownWordsReplaceAGroups() {
        val g = Groups(mapOf("food" to listOf("Quán Ngon"), "talk" to emptyList()))
        assertEquals("food", g.match("quan ngon", "com.x"))
        assertEquals(null, g.match("ShopeeFood", "com.x"))
        assertEquals(null, g.match("Viber", "com.x"))
        assertEquals(listOf("a", "b c", "d"), Groups.parse(" a, b c;d\n a,, "))
    }

    @Test
    fun noWordIsListedTwice() {
        val all = Groups.ALL.flatMap { g -> g.words.map { Groups.clean(it) to g.id } }.distinct()
        val twice = all.groupBy { it.first }.filter { it.value.size > 1 }
        assertTrue("$twice", twice.isEmpty())
        assertEquals(Groups.ALL.size, Groups.ALL.map { it.id }.toSet().size)
    }
}
