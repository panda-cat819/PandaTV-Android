package com.pandatv.android.data

import com.pandatv.android.model.AggregatedVideo
import com.pandatv.android.model.CMSCategory
import com.pandatv.android.model.Episode
import com.pandatv.android.model.ExploreCategory
import com.pandatv.android.model.ExplorePlatform
import com.pandatv.android.model.ExploreSortOrder
import com.pandatv.android.model.PlaySourceGroup
import com.pandatv.android.model.VideoItem
import com.pandatv.android.model.VideoSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class AppleCMSClient(
    private val proxyPrefixProvider: () -> String
) {
    private val userAgent =
        "Mozilla/5.0 (Linux; Android 11; Pixel 5) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val fastClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val categoryCache = ConcurrentHashMap<String, List<CMSCategory>>()

    private fun resolveUrl(target: String): String {
        val prefix = proxyPrefixProvider().trim()
        if (prefix.isEmpty()) return target
        return prefix + URLEncoder.encode(target, "UTF-8")
    }

    suspend fun fetchRawText(url: String, fast: Boolean = false): String = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(resolveUrl(url))
            .header("User-Agent", userAgent)
            .header("Accept", "application/json, text/plain, */*")
            .build()
        val activeClient = if (fast) fastClient else client
        activeClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            resp.body?.string() ?: ""
        }
    }

    suspend fun search(source: VideoSource, query: String, page: Int = 1): List<VideoItem> {
        var lastError: Throwable? = null
        for (candidate in source.allCandidateURLs.take(2)) {
            val url = buildUrl(candidate, mapOf("ac" to "detail", "wd" to query, "pg" to page.toString())) ?: continue
            try {
                return fetchVideos(url, source, fast = true)
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw lastError ?: IllegalStateException("搜尋失敗")
    }

    fun searchStream(sources: List<VideoSource>, query: String): Flow<Pair<String, List<VideoItem>>> = channelFlow {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || sources.isEmpty()) return@channelFlow
        for (source in sources) {
            launch(Dispatchers.IO) {
                val batch = runCatching { search(source, trimmed) }.getOrDefault(emptyList())
                send(source.name to batch)
            }
        }
    }

    suspend fun fetchLatest(
        source: VideoSource,
        page: Int = 1,
        typeID: String? = null,
        sort: ExploreSortOrder = ExploreSortOrder.LATEST
    ): List<VideoItem> {
        var lastError: Throwable? = null
        val params = mutableMapOf("ac" to "detail", "pg" to page.toString())
        if (!typeID.isNullOrBlank()) params["t"] = typeID
        if (sort == ExploreSortOrder.POPULAR) params["by"] = "hits"

        for (candidate in source.allCandidateURLs) {
            val url = buildUrl(candidate, params) ?: continue
            try {
                return fetchVideos(url, source, fast = false)
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw lastError ?: IllegalStateException("載入失敗")
    }

    suspend fun fetchCategories(source: VideoSource): List<CMSCategory> {
        categoryCache[source.id]?.takeIf { it.isNotEmpty() }?.let { return it }
        for (candidate in source.allCandidateURLs) {
            val url = buildUrl(candidate, mapOf("ac" to "list", "pg" to "1")) ?: continue
            val parsed = runCatching {
                val body = fetchRawText(url)
                val obj = json.parseToJsonElement(body) as? JsonObject ?: return@runCatching emptyList()
                val arr = obj["class"] as? JsonArray ?: return@runCatching emptyList()
                arr.mapNotNull { elem ->
                    val o = elem as? JsonObject ?: return@mapNotNull null
                    val id = o["type_id"]?.str()?.trim().orEmpty()
                    val name = o["type_name"]?.str()?.trim().orEmpty()
                    val pid = o["type_pid"]?.str()?.trim().orEmpty().ifEmpty { "0" }
                    if (id.isEmpty() || name.isEmpty()) null else CMSCategory(id, pid, name)
                }
            }.getOrDefault(emptyList())
            if (parsed.isNotEmpty()) {
                categoryCache[source.id] = parsed
                return parsed
            }
        }
        return emptyList()
    }

    suspend fun fetchExplore(
        sources: List<VideoSource>,
        platform: ExplorePlatform,
        category: ExploreCategory,
        sort: ExploreSortOrder = ExploreSortOrder.LATEST,
        page: Int = 1
    ): List<AggregatedVideo> {
        if (sources.isEmpty()) return emptyList()
        val targetSources = sources.take(6)

        val rawVideos = if (targetSources.size == 1) {
            fetchByPlatformAndCategory(targetSources.first(), platform, category, sort, page)
        } else {
            coroutineScope {
                targetSources.map { src ->
                    async(Dispatchers.IO) {
                        runCatching {
                            fetchByPlatformAndCategory(src, platform, category, sort, page)
                        }.getOrDefault(emptyList())
                    }
                }.awaitAll().flatten()
            }
        }
        return sortAggregated(aggregate(rawVideos), sort)
    }

    suspend fun fetchByPlatformAndCategory(
        source: VideoSource,
        platform: ExplorePlatform,
        category: ExploreCategory,
        sort: ExploreSortOrder = ExploreSortOrder.LATEST,
        page: Int = 1
    ): List<VideoItem> {
        val fetched = if (platform == ExplorePlatform.ALL) {
            if (category == ExploreCategory.LATEST) {
                val raw = fetchLatest(source, page = page, sort = sort)
                val filtered = raw.filter { isAllowedInLatest(it) }.toMutableList()
                if (filtered.size < 8) {
                    val nextRaw = runCatching { fetchLatest(source, page = page + 1, sort = sort) }.getOrDefault(emptyList())
                    val seen = filtered.map { it.id }.toMutableSet()
                    for (item in nextRaw) {
                        if (isAllowedInLatest(item) && seen.add(item.id)) {
                            filtered.add(item)
                        }
                    }
                }
                filtered
            } else {
                fetchFilteredCategory(source, category, sort, page)
            }
        } else {
            fetchPlatformVideos(source, platform, category, sort, page)
        }
        return sortVideos(fetched, sort)
    }

    private suspend fun fetchPlatformVideos(
        source: VideoSource,
        platform: ExplorePlatform,
        subCategory: ExploreCategory,
        sort: ExploreSortOrder,
        page: Int
    ): List<VideoItem> {
        val allCats = fetchCategories(source)
        val platformMatched = allCats.filter { matchesPlatformKeyword(it.name, platform) }

        if (platformMatched.isNotEmpty()) {
            val targetIDs = platformMatched.take(3).map { it.id }
            val combined = coroutineScope {
                targetIDs.map { tid ->
                    async(Dispatchers.IO) {
                        runCatching { fetchLatest(source, page = page, typeID = tid, sort = sort) }.getOrDefault(emptyList())
                    }
                }.awaitAll().flatten().distinctBy { it.id }
            }
            if (combined.isNotEmpty()) {
                return applySubCategoryFilter(combined, subCategory)
            }
        }

        val keywords = platformSearchKeywords(platform, subCategory, page)
        if (keywords.isNotEmpty()) {
            val searched = coroutineScope {
                keywords.map { kw ->
                    async(Dispatchers.IO) {
                        runCatching { search(source, kw, page = 1) }.getOrDefault(emptyList())
                    }
                }.awaitAll().flatten().distinctBy { it.title.trim().lowercase() }
            }
            if (searched.isNotEmpty()) {
                return applySubCategoryFilter(searched, subCategory)
            }
        }

        val fallbackCat = if (subCategory == ExploreCategory.LATEST) {
            if (platform == ExplorePlatform.DISNEY) ExploreCategory.ANIME else ExploreCategory.DRAMA
        } else subCategory
        val relatedMatches = allCats.filter { matchesKeyword(it.name, fallbackCat) }
        val preferredSub = relatedMatches.firstOrNull {
            it.name.contains("欧美") || it.name.contains("歐美") || it.name.contains("美剧") || it.name.contains("短剧")
        } ?: relatedMatches.firstOrNull()
        if (preferredSub != null) {
            val videos = runCatching { fetchLatest(source, page = page, typeID = preferredSub.id, sort = sort) }.getOrDefault(emptyList())
            if (videos.isNotEmpty()) return videos
        }
        return emptyList()
    }

    private fun applySubCategoryFilter(items: List<VideoItem>, subCategory: ExploreCategory): List<VideoItem> {
        val filtered = if (subCategory == ExploreCategory.LATEST) {
            items.filter { isAllowedInLatest(it) }
        } else {
            items.filter { matchesKeyword(it.category.orEmpty(), subCategory) }
        }
        return filtered.ifEmpty { items }
    }

    private suspend fun fetchFilteredCategory(
        source: VideoSource,
        category: ExploreCategory,
        sort: ExploreSortOrder,
        page: Int
    ): List<VideoItem> {
        val allCats = fetchCategories(source)
        val matched = allCats.filter { matchesKeyword(it.name, category) }

        matched.firstOrNull { it.parentID == "0" || it.parentID.isEmpty() }?.let { parent ->
            val list = runCatching { fetchLatest(source, page = page, typeID = parent.id, sort = sort) }.getOrDefault(emptyList())
            if (list.isNotEmpty()) return list
        }

        val subs = matched.filter { it.parentID != "0" && it.parentID.isNotEmpty() }
        val targetIDs = (subs.ifEmpty { matched }).take(3).map { it.id }
        if (targetIDs.isNotEmpty()) {
            val combined = coroutineScope {
                targetIDs.map { tid ->
                    async(Dispatchers.IO) {
                        runCatching { fetchLatest(source, page = page, typeID = tid, sort = sort) }.getOrDefault(emptyList())
                    }
                }.awaitAll().flatten().distinctBy { it.id }
            }
            if (combined.isNotEmpty()) return combined
        }

        val fallback = fetchLatest(source, page = page, sort = sort)
        val filtered = fallback.filter { matchesKeyword(it.category.orEmpty(), category) }
        return filtered.ifEmpty { fallback }
    }

    private fun platformSearchKeywords(platform: ExplorePlatform, subCategory: ExploreCategory, page: Int): List<String> = when (platform) {
        ExplorePlatform.NETFLIX -> when {
            subCategory == ExploreCategory.ANIME && page == 1 -> listOf("赛博朋克", "恶魔城", "刃牙", "终末的女武神", "鬼武者", "冥王")
            subCategory == ExploreCategory.MOVIE && page == 1 -> listOf("红色通缉令", "惊天营救", "灰影人", "不要抬头", "利刃出鞘", "爱尔兰人")
            subCategory == ExploreCategory.VARIETY && page == 1 -> listOf("体能之巅", "黑白大厨", "单身即地狱", "魔鬼的计谋", "璀璨帝国")
            page == 1 -> listOf("Netflix", "奈飞", "鱿鱼游戏", "怪奇物语", "黑镜", "猎魔人")
            page == 2 -> listOf("星期三", "纸钞屋", "王冠", "三体", "黑暗荣耀", "海贼王")
            else -> emptyList()
        }
        ExplorePlatform.DISNEY -> when {
            subCategory == ExploreCategory.ANIME && page == 1 -> listOf("疯狂动物城", "冰雪奇缘", "头脑特工队", "寻梦环游记", "玩具总动员", "超能陆战队")
            subCategory == ExploreCategory.MOVIE && page == 1 -> listOf("复仇者联盟", "阿凡达", "加勒比海盗", "银河护卫队", "死侍", "漫威")
            subCategory == ExploreCategory.DRAMA && page == 1 -> listOf("曼达洛人", "洛基", "幕府将军", "超异能族", "熊家餐馆", "星球大战")
            subCategory == ExploreCategory.VARIETY && page == 1 -> listOf("迪士尼", "国家地理", "米老鼠", "皮克斯")
            page == 1 -> listOf("迪士尼", "Disney", "漫威", "皮克斯", "复仇者", "疯狂动物城")
            page == 2 -> listOf("冰雪奇缘", "星球大战", "玩具总动员", "加勒比海盗", "阿凡达", "头脑特工队")
            else -> emptyList()
        }
        ExplorePlatform.HBO -> when {
            subCategory == ExploreCategory.MOVIE && page == 1 -> listOf("沙丘", "蝙蝠侠", "小丑", "黑客帝国", "指环王", "哈利波特")
            subCategory == ExploreCategory.ANIME && page == 1 -> listOf("瑞克和莫蒂", "哈莉奎茵", "蝙蝠侠", "正义联盟", "探险活宝")
            subCategory == ExploreCategory.VARIETY && page == 1 -> listOf("上周今夜秀", "HBO", "脱口秀", "纪录片")
            page == 1 -> listOf("HBO", "权力的游戏", "龙之家族", "最后生还者", "白莲花", "真探")
            page == 2 -> listOf("西部世界", "继承之战", "亢奋", "企鹅人", "黑道家族", "切尔诺贝利")
            else -> emptyList()
        }
        ExplorePlatform.HONGGUO -> when (page) {
            1 -> listOf("红果", "短剧", "霸总", "闪婚", "重生", "战神")
            2 -> listOf("甜宠", "逆袭", "穿越", "古装", "豪门", "神医")
            else -> emptyList()
        }
        ExplorePlatform.ALL -> emptyList()
    }

    private fun matchesPlatformKeyword(name: String, platform: ExplorePlatform): Boolean {
        val t = name.trim()
        if (t.isEmpty()) return false
        val lower = t.lowercase()
        return when (platform) {
            ExplorePlatform.ALL -> true
            ExplorePlatform.NETFLIX -> listOf("netflix", "奈飞", "奈飛", "网飞", "網飛").any { lower.contains(it) }
            ExplorePlatform.DISNEY -> listOf("disney", "迪士尼", "迪斯尼", "皮克斯", "漫威").any { lower.contains(it) }
            ExplorePlatform.HBO -> listOf("hbo", "hbomax").any { lower.contains(it) }
            ExplorePlatform.HONGGUO -> listOf("红果", "紅果", "短剧", "短劇", "爽文短剧", "爽文短劇", "微短剧", "微短劇", "反转爽剧", "女频恋爱", "脑洞悬疑", "现代都市", "古装仙侠", "重生民国").any { t.contains(it) }
        }
    }

    suspend fun fetchDetail(source: VideoSource, vodID: String): VideoItem? {
        for (candidate in source.allCandidateURLs) {
            val url = buildUrl(candidate, mapOf("ac" to "detail", "ids" to vodID)) ?: continue
            val item = runCatching { fetchVideos(url, source).firstOrNull() }.getOrNull()
            if (item != null) return item
        }
        return null
    }

    suspend fun ping(source: VideoSource): Int? = withContext(Dispatchers.IO) {
        for (candidate in source.allCandidateURLs) {
            val url = buildUrl(candidate, mapOf("ac" to "list", "pg" to "1")) ?: continue
            val start = System.currentTimeMillis()
            val ok = runCatching {
                fetchRawText(url, fast = true).isNotEmpty()
            }.getOrDefault(false)
            if (ok) return@withContext (System.currentTimeMillis() - start).toInt()
        }
        null
    }

    private suspend fun fetchVideos(url: String, source: VideoSource, fast: Boolean = false): List<VideoItem> {
        val body = fetchRawText(url, fast = fast)
        val root = json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        val list = root["list"] as? JsonArray ?: return emptyList()

        return list.mapNotNull { elem ->
            val o = elem as? JsonObject ?: return@mapNotNull null
            val title = o["vod_name"]?.str()?.trim().orEmpty()
            val vodId = o["vod_id"]?.str()?.trim().orEmpty()
            if (title.isEmpty() || vodId.isEmpty()) return@mapNotNull null

            val groups = parsePlayGroups(
                o["vod_play_from"]?.str().orEmpty(),
                o["vod_play_url"]?.str().orEmpty()
            )
            val hits = o["vod_hits"]?.str()?.toIntOrNull()
                ?: o["vod_hits_month"]?.str()?.toIntOrNull()
                ?: 0
            val score = o["vod_douban_score"]?.str()?.toDoubleOrNull()
                ?: o["vod_score"]?.str()?.toDoubleOrNull()
                ?: 0.0

            VideoItem(
                vodID = vodId,
                sourceID = source.id,
                sourceName = source.name,
                title = title,
                posterURL = o["vod_pic"]?.str()?.trim()?.takeIf { it.isNotEmpty() },
                remarks = o["vod_remarks"]?.str()?.trim()?.takeIf { it.isNotEmpty() },
                year = o["vod_year"]?.str()?.trim()?.takeIf { it.isNotEmpty() },
                area = o["vod_area"]?.str()?.trim()?.takeIf { it.isNotEmpty() },
                category = o["type_name"]?.str()?.trim()?.takeIf { it.isNotEmpty() },
                actors = o["vod_actor"]?.str()?.trim()?.takeIf { it.isNotEmpty() },
                director = o["vod_director"]?.str()?.trim()?.takeIf { it.isNotEmpty() },
                synopsis = stripHtml(o["vod_content"]?.str()),
                hits = hits,
                score = score,
                updatedTime = o["vod_time"]?.str()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: o["vod_pubdate"]?.str()?.trim()?.takeIf { it.isNotEmpty() },
                playGroups = groups
            )
        }
    }

    private fun buildUrl(base: String, params: Map<String, String>): String? {
        val parsed = base.toHttpUrlOrNull() ?: return null
        val builder = parsed.newBuilder()
        params.forEach { (k, v) -> builder.setQueryParameter(k, v) }
        return builder.build().toString()
    }

    private fun isAllowedInLatest(item: VideoItem): Boolean {
        val cat = item.category.orEmpty().trim()
        if (cat.isEmpty()) return true
        val excluded = listOf(
            "体育", "體育", "足球", "篮球", "籃球", "网球", "網球", "斯诺克", "赛事", "賽事",
            "综艺", "綜藝", "真人秀", "脱口秀", "脫口秀", "晚会", "晚會",
            "解说", "解說", "预告", "預告", "资讯", "資訊", "新闻", "新聞",
            "伦理", "倫理", "福利", "写真", "寫真", "音乐", "音樂", "演唱会", "演唱會"
        )
        if (excluded.any { cat.contains(it) }) return false
        return matchesKeyword(cat, ExploreCategory.MOVIE) ||
            matchesKeyword(cat, ExploreCategory.DRAMA) ||
            matchesKeyword(cat, ExploreCategory.ANIME)
    }

    private fun matchesKeyword(name: String, category: ExploreCategory): Boolean {
        val t = name.trim()
        if (t.isEmpty()) return false
        return when (category) {
            ExploreCategory.LATEST -> true
            ExploreCategory.MOVIE -> {
                if (t.contains("解说") || t.contains("解說") || t.contains("预告") || t.contains("預告")) false
                else listOf("电影", "電影", "动作片", "動作片", "喜剧片", "喜劇片", "爱情片", "愛情片", "科幻片", "恐怖片", "剧情片", "劇情片", "战争片", "戰爭片", "纪录片", "紀錄片", "动画片", "悬疑片", "犯罪片", "奇幻片", "惊悚片", "灾难片").any { t.contains(it) }
            }
            ExploreCategory.DRAMA -> listOf("连续剧", "連續劇", "电视剧", "電視劇", "国产剧", "國產劇", "大陆剧", "港台剧", "香港剧", "台湾剧", "日韩剧", "欧美剧", "海外剧", "韩剧", "美剧", "日剧", "台剧", "泰剧", "短剧", "剧集").any { t.contains(it) }
            ExploreCategory.VARIETY -> listOf("综艺", "綜藝", "大陆综艺", "港台综艺", "日韩综艺", "欧美综艺", "真人秀", "脱口秀", "晚会").any { t.contains(it) }
            ExploreCategory.ANIME -> listOf("动漫", "動漫", "动画", "動畫", "番剧", "国漫", "日漫", "欧美动漫", "日本动漫", "国产动漫", "新番").any { t.contains(it) }
        }
    }

    private fun stripHtml(html: String?): String? {
        if (html.isNullOrBlank()) return null
        return html.replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    private fun JsonElement.str(): String? = runCatching { jsonPrimitive.contentOrNull }.getOrNull()

    companion object {
        fun sortVideos(videos: List<VideoItem>, sort: ExploreSortOrder): List<VideoItem> = when (sort) {
            ExploreSortOrder.LATEST -> videos.sortedWith(
                compareByDescending<VideoItem> { it.releaseYearInt }
                    .thenByDescending { it.updatedTime.orEmpty() }
            )
            ExploreSortOrder.POPULAR -> videos.sortedWith(
                compareByDescending<VideoItem> { it.hits }
                    .thenByDescending { it.score }
                    .thenByDescending { it.releaseYearInt }
                    .thenByDescending { it.updatedTime.orEmpty() }
            )
        }

        fun sortAggregated(items: List<AggregatedVideo>, sort: ExploreSortOrder): List<AggregatedVideo> = when (sort) {
            ExploreSortOrder.LATEST -> items.sortedWith(
                compareByDescending<AggregatedVideo> { agg -> agg.variants.maxOfOrNull { it.releaseYearInt } ?: agg.primary.releaseYearInt }
                    .thenByDescending { agg -> agg.variants.mapNotNull { it.updatedTime }.maxOrNull().orEmpty() }
            )
            ExploreSortOrder.POPULAR -> items.sortedWith(
                compareByDescending<AggregatedVideo> { agg -> agg.variants.maxOfOrNull { it.hits } ?: 0 }
                    .thenByDescending { agg -> agg.variants.maxOfOrNull { it.score } ?: 0.0 }
                    .thenByDescending { agg -> agg.variants.maxOfOrNull { it.releaseYearInt } ?: 0 }
            )
        }

        fun parsePlayGroups(playFrom: String, playURL: String): List<PlaySourceGroup> {
            val fromParts = playFrom.split("$$$")
            val urlParts = playURL.split("$$$")
            val groups = mutableListOf<PlaySourceGroup>()

            urlParts.forEachIndexed { idx, rawGroup ->
                val groupName = fromParts.getOrNull(idx)?.trim().orEmpty().ifEmpty { "線路 ${idx + 1}" }
                val episodes = mutableListOf<Episode>()
                rawGroup.split("#").map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { epIdx, token ->
                    val parts = token.split("$")
                    val epTitle = if (parts.size >= 2) parts[0].trim().ifEmpty { "第 ${epIdx + 1} 集" } else "第 ${epIdx + 1} 集"
                    val epUrl = (if (parts.size >= 2) parts[1] else parts[0]).trim()
                    if (epUrl.startsWith("http://", true) || epUrl.startsWith("https://", true)) {
                        episodes.add(Episode(title = epTitle, url = epUrl, index = epIdx))
                    }
                }
                if (episodes.isNotEmpty()) {
                    groups.add(PlaySourceGroup(name = groupName, episodes = episodes))
                }
            }
            return groups.sortedByDescending { it.isDirectPlayable }
        }

        fun aggregate(videos: List<VideoItem>): List<AggregatedVideo> {
            val map = LinkedHashMap<String, MutableList<VideoItem>>()
            for (v in videos) {
                val key = v.title.trim().lowercase()
                map.getOrPut(key) { mutableListOf() }.add(v)
            }
            val aggregated = map.map { (key, variants) ->
                val primary = variants.firstOrNull { it.preferredPlayGroup?.isDirectPlayable == true && !it.posterURL.isNullOrBlank() }
                    ?: variants.firstOrNull { it.preferredPlayGroup?.isDirectPlayable == true }
                    ?: variants.first()
                AggregatedVideo(normalizedTitle = key, primary = primary, variants = variants)
            }
            return sortAggregated(aggregated, ExploreSortOrder.LATEST)
        }
    }
}
