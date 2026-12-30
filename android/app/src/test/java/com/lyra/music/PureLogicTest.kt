package com.lyra.music

import com.lyra.music.core.AddressParser
import com.lyra.music.core.ApiJson
import com.lyra.music.core.CtrSeek
import com.lyra.music.core.FavoriteIdsResponse
import com.lyra.music.core.HomeResponse
import com.lyra.music.core.Lrc
import com.lyra.music.core.fingerprintOf
import com.lyra.music.core.normalizeFingerprint
import com.lyra.music.core.sameFingerprint
import com.lyra.music.core.FavoriteCategory
import com.lyra.music.ui.FavFilter
import com.lyra.music.ui.categoryDisplayName
import com.lyra.music.ui.categoryNameError
import com.lyra.music.ui.customCategories
import com.lyra.music.ui.defaultCategory
import com.lyra.music.ui.matchesFavFilter
import com.lyra.music.ui.normalizeCategoryName
import com.lyra.music.ui.resolveFavoriteCategoryId
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable
private data class CategoryBody(val categoryId: Long? = null)

class PureLogicTest {

    // ---------------------------------------------------------------- CTR seek math

    @Test
    fun counterStartsAtIvAndIncrementsLow64Bits() {
        val iv = ByteArray(16) { it.toByte() }
        assertArrayEquals(iv, CtrSeek.counterFor(iv, 0))

        val c1 = CtrSeek.counterFor(iv, 1)
        assertEquals((iv[15] + 1).toByte(), c1[15])
        assertEquals(iv[14], c1[14])

        // 0x...FF + 1 carries into the previous byte
        val ff = ByteArray(16) { 0x10 }
        ff[15] = 0xFF.toByte()
        val carried = CtrSeek.counterFor(ff, 1)
        assertEquals(0x00.toByte(), carried[15])
        assertEquals(0x11.toByte(), carried[14])
        assertEquals(0x10.toByte(), carried[7]) // nonce part untouched
        assertEquals(0x10.toByte(), carried[8])
    }

    @Test
    fun counterCarryAcrossManyBytes() {
        val iv = ByteArray(16)
        for (i in 8..15) iv[i] = 0xFF.toByte()
        val c = CtrSeek.counterFor(iv, 1)
        for (i in 8..15) assertEquals(0x00.toByte(), c[i])
        assertEquals(0x00.toByte(), c[7])
        // 0xFFFFFFFFFFFFFFFF + 0x100000000 wraps to 0x00000000FFFFFFFF
        val c2 = CtrSeek.counterFor(iv, 0x1_0000_0000L)
        assertEquals(0x00.toByte(), c2[8])
        assertEquals(0x00.toByte(), c2[11])
        assertEquals(0xFF.toByte(), c2[12])
        assertEquals(0xFF.toByte(), c2[15])
    }

    @Test
    fun blockAndSkip() {
        assertEquals(0L, CtrSeek.blockOf(0))
        assertEquals(0L, CtrSeek.blockOf(15))
        assertEquals(1L, CtrSeek.blockOf(16))
        assertEquals(0, CtrSeek.skipInBlock(0))
        assertEquals(15, CtrSeek.skipInBlock(31))
        assertEquals(0, CtrSeek.skipInBlock(32))
    }

    /** Encrypting sequentially and decrypting from arbitrary offsets with counterFor must match. */
    @Test
    fun seekableDecryptionMatchesPlaintextAtAnyOffset() {
        val key = SecretKeySpec(ByteArray(32) { (it * 7 + 3).toByte() }, "AES")
        val iv = ByteArray(16) { (it * 11 + 5).toByte() }
        val plain = ByteArray(10_000) { (it * 31 % 251).toByte() }

        val enc = Cipher.getInstance("AES/CTR/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(iv)) }
        val cipherText = enc.doFinal(plain)

        for (offset in listOf(0, 1, 15, 16, 17, 999, 4096, 9999)) {
            val len = minOf(777, plain.size - offset)
            val block = CtrSeek.blockOf(offset.toLong())
            val skip = CtrSeek.skipInBlock(offset.toLong())
            val dec = Cipher.getInstance("AES/CTR/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, IvParameterSpec(CtrSeek.counterFor(iv, block)))
            }
            val from = (block * 16).toInt()
            val chunk = cipherText.copyOfRange(from, from + skip + len)
            // Bytes before the offset still advance the keystream; their plaintext is dropped.
            if (skip > 0) dec.update(chunk, 0, skip)
            val out = dec.update(chunk, skip, len)
            assertArrayEquals("offset=$offset", plain.copyOfRange(offset, offset + len), out)
        }
    }

    // ---------------------------------------------------------------- LRC

    @Test
    fun lrcParsesTimestampsAndMultipleTags() {
        val text = """
            [ti:海阔天空]
            [00:12.50]第一行
            [00:15.005]第二行
            [00:20.5][01:05.25]重复副歌
            [01:02]整秒
            无时间标签的行
        """.trimIndent()
        val lines = Lrc.parse(text)
        assertEquals(5, lines.size)
        assertEquals(12_500L, lines[0].timeMs)
        assertEquals("第一行", lines[0].text)
        assertEquals(15_005L, lines[1].timeMs)
        assertEquals(20_500L, lines[2].timeMs)
        assertEquals(62_000L, lines[3].timeMs)
        assertEquals("整秒", lines[3].text)
        assertEquals(65_250L, lines[4].timeMs)
        assertEquals("重复副歌", lines[4].text)
    }

    @Test
    fun lrcCurrentIndexBoundaries() {
        val lines = Lrc.parse("[00:01.00]a\n[00:03.00]b\n[00:05.00]c")
        assertEquals(-1, Lrc.currentIndex(lines, 0))
        assertEquals(-1, Lrc.currentIndex(lines, 999))
        assertEquals(0, Lrc.currentIndex(lines, 1_000))
        assertEquals(0, Lrc.currentIndex(lines, 2_999))
        assertEquals(1, Lrc.currentIndex(lines, 3_000))
        assertEquals(2, Lrc.currentIndex(lines, 60_000))
        assertEquals(-1, Lrc.currentIndex(emptyList(), 5_000))
    }

    // ---------------------------------------------------------------- address parsing

    @Test
    fun parsesLanAddresses() {
        assertEquals("192.168.81.128" to 8443, AddressParser.parse("192.168.81.128").let { it!!.host to it.port })
        assertEquals("192.168.81.128" to 9000, AddressParser.parse("192.168.81.128:9000").let { it!!.host to it.port })
        assertEquals("nas.local" to 8443, AddressParser.parse("https://nas.local/").let { it!!.host to it.port })
        assertEquals("nas.local" to 7443, AddressParser.parse("  https://nas.local:7443/app  ").let { it!!.host to it.port })
        assertEquals("fd00::1" to 8443, AddressParser.parse("[fd00::1]").let { it!!.host to it.port })
        assertEquals("fd00::1" to 8444, AddressParser.parse("[fd00::1]:8444").let { it!!.host to it.port })
        assertEquals("10.0.0.2" to 8443, AddressParser.parse("10.0.0.2", defaultPort = 8443).let { it!!.host to it.port })
    }

    @Test
    fun rejectsInvalidAddresses() {
        assertNull(AddressParser.parse(""))
        assertNull(AddressParser.parse("   "))
        assertNull(AddressParser.parse("192.168.1.1:abc"))
        assertNull(AddressParser.parse("192.168.1.1:0"))
        assertNull(AddressParser.parse("192.168.1.1:70000"))
        assertNull(AddressParser.parse("bad host"))
        assertNull(AddressParser.parse("http://"))
        assertNull(AddressParser.parse("nas!local"))
    }

    // ---------------------------------------------------------------- fingerprints

    @Test
    fun fingerprintMatchesSha256Vector() {
        val fp = fingerprintOf("abc".toByteArray())
        assertEquals("BA:78:16:BF:8F:01:CF:EA:41:41:40:DE:5D:AE:22:23:B0:03:61:A3:96:17:7A:9C:B4:10:FF:61:F2:00:15:AD", fp)
        assertEquals(64, normalizeFingerprint(fp).length)
        assertTrue(sameFingerprint(fp, fp.lowercase().replace(":", "")))
        assertFalse(sameFingerprint(fp, fp.dropLast(2) + "00"))
        assertFalse(sameFingerprint(fp, "short"))
    }

    // ---------------------------------------------------------------- favorites: categories & collections

    @Test
    fun categoryNameNormalizationAndValidation() {
        assertEquals("深夜循环", normalizeCategoryName("  深夜循环  "))
        assertEquals("a b c", normalizeCategoryName("a   b\t c"))
        assertNull(categoryNameError(" 华语流行 "))
        assertEquals("分类名称不能为空", categoryNameError("   "))
        assertNull(categoryNameError("一".repeat(24)))
        assertEquals("分类名称最多 24 个字符", categoryNameError("一".repeat(25)))
        // Emoji are single code points but two UTF-16 chars: the limit counts code points.
        assertNull(categoryNameError("🎵".repeat(24)))
        assertEquals("分类名称最多 24 个字符", categoryNameError("🎵".repeat(25)))
    }

    @Test
    fun favoriteFilterMatchesAllDefaultAndCategories() {
        assertTrue(matchesFavFilter(null, FavFilter.All))
        assertTrue(matchesFavFilter(3L, FavFilter.All))
        // The default category is every favorite without an explicit category_id.
        assertTrue(matchesFavFilter(null, FavFilter.Default))
        assertFalse(matchesFavFilter(3L, FavFilter.Default))
        assertTrue(matchesFavFilter(3L, FavFilter.Category(3)))
        assertFalse(matchesFavFilter(null, FavFilter.Category(3)))
        assertFalse(matchesFavFilter(4L, FavFilter.Category(3)))
    }

    @Test
    fun defaultCategoryIsDetectedAndNamed() {
        val cats = listOf(
            FavoriteCategory(id = 0, name = "默认收藏夹", isDefault = true, itemCount = 4),
            FavoriteCategory(id = 3, name = "深夜循环", itemCount = 2),
        )
        assertEquals(0L, defaultCategory(cats)?.id)
        assertEquals(listOf(3L), customCategories(cats).map { it.id })
        assertEquals("默认收藏夹", categoryDisplayName(cats, null))
        assertEquals("默认收藏夹", categoryDisplayName(cats, 0))
        assertEquals("深夜循环", categoryDisplayName(cats, 3))
        // Fallback when the category list has not loaded yet or the id is unknown.
        assertEquals("默认收藏夹", categoryDisplayName(emptyList(), 9))
    }

    @Test
    fun favoriteCategoryIdZeroOrNullMeansDefault() {
        assertNull(resolveFavoriteCategoryId(null))
        assertNull(resolveFavoriteCategoryId(0))
        assertNull(resolveFavoriteCategoryId(-1))
        assertEquals(5L, resolveFavoriteCategoryId(5))
    }

    @Test
    fun homeResponseDecodesFavoritesPayload() {
        val raw = """
            {"stats":{"tracks":3},
             "favorite_albums":[{"id":5,"title":"范特西","album_artist":"周杰伦","favorite":true,"category_id":2}],
             "favorite_folders":[{"id":7,"name":"周杰伦","total_count":9,"favorite":true}],
             "favorite_categories":[{"id":0,"name":"默认收藏夹","is_default":true,"track_count":2,"album_count":0,"folder_count":0,"item_count":2},
                                    {"id":2,"name":"华语","track_count":1,"album_count":1,"folder_count":1,"item_count":3}]}
        """.trimIndent()
        val home = ApiJson.json.decodeFromString<HomeResponse>(raw)
        assertEquals(5L, home.favoriteAlbums.single().id)
        assertTrue(home.favoriteAlbums.single().favorite)
        assertEquals(2L, home.favoriteAlbums.single().categoryId)
        assertEquals(7L, home.favoriteFolders.single().id)
        assertEquals(9, home.favoriteFolders.single().totalCount)
        assertEquals(2, home.favoriteCategories.size)
        assertTrue(home.favoriteCategories.first().isDefault)
        assertEquals("默认收藏夹", home.favoriteCategories.first().name)
        assertEquals(2, home.favoriteCategories.first().itemCount)
        assertEquals(3, home.favoriteCategories.last().itemCount)
        // Absent fields keep their defaults so an older server payload still decodes.
        assertTrue(home.recent.isEmpty())
    }

    @Test
    fun favoriteIdsDecodesAlbumAndFolderIds() {
        val ids = ApiJson.json.decodeFromString<FavoriteIdsResponse>("""{"ids":[1,2],"album_ids":[3],"folder_ids":[4,5]}""")
        assertEquals(listOf(1L, 2L), ids.ids)
        assertEquals(listOf(3L), ids.albumIds)
        assertEquals(listOf(4L, 5L), ids.folderIds)
        // Older servers only send track ids.
        val old = ApiJson.json.decodeFromString<FavoriteIdsResponse>("""{"ids":[9]}""")
        assertEquals(listOf(9L), old.ids)
        assertTrue(old.albumIds.isEmpty() && old.folderIds.isEmpty())
    }

    @Test
    fun setCategoryBodyOmitsNullSoServerTreatsItAsDefault() {
        assertEquals("""{"category_id":7}""", ApiJson.json.encodeToString(CategoryBody(7)))
        assertEquals("{}", ApiJson.json.encodeToString(CategoryBody(null)))
    }
}
