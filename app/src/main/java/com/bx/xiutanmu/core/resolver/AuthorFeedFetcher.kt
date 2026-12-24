package com.bx.xiutanmu.core.resolver

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** 短链预解析结果（保留跳转后 URL 与 HTTP 状态码，用于真实报错展示） */
data class ResolvedLink(
    val finalUrl: String,
    val httpCode: Int?,
    val error: String? = null,
)

/**
 * 作者主页批量拉取：分享口令清洗 + 短链 302 预解析 + 抖音桌面版改写 + 通道 A（yt-dlp）+ 通道 B DOM JS。
 */
object AuthorFeedFetcher {

    private val SHARE_URL_REGEX = Regex("""https?://[^\s\u4e00-\u9fa5<>"]+""", RegexOption.IGNORE_CASE)
    private const val TRAILING_PUNCT = ".,;:!?)]}>'\"，。；：！？】）】"

    fun cleanSharedUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val matched = SHARE_URL_REGEX.find(raw)?.value ?: return null
        return matched.trimEnd { it in TRAILING_PUNCT }.takeIf { it.length > "https://".length }
    }

    /**
     * 将移动端受限作者主页自动改写为桌面版：
     * - `iesdouyin.com/share/user/<sec_uid>` → `https://www.douyin.com/user/<sec_uid>`
     * - `m.bilibili.com/space/<mid>` → `https://space.bilibili.com/<mid>`
     */
    fun normalizeAuthorUrl(url: String): String {
        val dy = Regex("""(?i)iesdouyin\.com/share/user/([^/?#]+)""").find(url)
        if (dy != null) {
            return "https://www.douyin.com/user/${dy.groupValues[1]}"
        }
        val bili = Regex("""(?i)m\.bilibili\.com/space/(\d+)""").find(url)
        if (bili != null) {
            return "https://space.bilibili.com/${bili.groupValues[1]}"
        }
        return url
    }

    suspend fun resolveShortUrlWithInfo(http: OkHttpClient, rawUrl: String): ResolvedLink = withContext(Dispatchers.IO) {
        val clean = cleanSharedUrl(rawUrl) ?: rawUrl.trim()
        try {
            val req = Request.Builder()
                .url(clean)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                val rewritten = normalizeAuthorUrl(resp.request.url.toString())
                ResolvedLink(finalUrl = rewritten, httpCode = resp.code)
            }
        } catch (e: Throwable) {
            ResolvedLink(finalUrl = normalizeAuthorUrl(clean), httpCode = null, error = e.message ?: e.javaClass.simpleName)
        }
    }

    suspend fun resolveShortUrl(http: OkHttpClient, rawUrl: String): String =
        resolveShortUrlWithInfo(http, rawUrl).finalUrl

    fun isDouyinUserPage(url: String): Boolean {
        val l = url.lowercase()
        return (l.contains("douyin.com/user/") || l.contains("iesdouyin.com/share/user/"))
    }

    fun isBilibiliSpacePage(url: String): Boolean {
        val l = url.lowercase()
        return l.contains("space.bilibili.com/") || l.contains("m.bilibili.com/space/")
    }

    fun isYouTubeVideoUrl(url: String): Boolean {
        val l = url.lowercase()
        return l.contains("youtube.com/watch") || l.contains("youtube.com/shorts/") || l.contains("youtu.be/")
    }

    suspend fun fetchViaChannelA(
        context: Context,
        resolvedUrl: String,
        start: Int = 1,
        end: Int = 25,
    ): Result<List<AuthorWorkItem>> = withContext(Dispatchers.IO) {
        YtDlpBridge.fetchPlaylistMetadata(context, resolvedUrl, start, end)
    }

    /**
     * 通道 B：在可见 WebView 渲染后提取当前页可见作品（标题、封面、链接）：
     * - 抖音主页：仅抓 `/video/`、`/note/`，排除 `#话题`，清洗「置顶」与点赞数；
     * - B站空间：优先取同卡片 `.bili-video-card__title` / `.title` / `a[title]` / `img[alt]`，补全 `https:` 封面，按 BV/AV 去重。
     */
    const val CHANNEL_B_DOM_JS = """
        (function(){try{
        var out=[];var seen={};var host=location.hostname.toLowerCase();
        var isBili=host.indexOf('bilibili.com')>=0;
        var isDy=host.indexOf('douyin.com')>=0;
        function normUrl(u){if(!u)return '';if(u.indexOf('//')===0)return 'https:'+u;return u;}
        function cleanTitle(t){
          return (t||'').replace(/^置顶\s*/,'').replace(/\b\d+(\.\d+)?万\b/g,'').replace(/^\d+\s+\d+\s+\d{1,2}:\d{2}\s*/,'').replace(/\s+/g,' ').trim();
        }
        document.querySelectorAll('a[href]').forEach(function(a){
          var h=normUrl(a.href||'');
          if(!h)return;
          if(isDy){
            if(h.indexOf('/video/')<0&&h.indexOf('/note/')<0)return;
            if(h.indexOf('/hashtag/')>=0||h.indexOf('#')===0)return;
            h=h.split('?')[0].split('#')[0];
          }else if(isBili){
            if(!/(\/video\/BV|\/video\/av)/i.test(h))return;
            var bm=h.match(/(BV[0-9A-Za-z]+|av\d+)/i);
            if(bm)h='https://www.bilibili.com/video/'+bm[1];
          }else{
            if(!/(\/video\/|\/note\/|\/BV|watch\?v=|aweme_id=)/i.test(h))return;
          }
          var key=h.split('?')[0].split('#')[0];
          if(isBili){var m=h.match(/(BV[0-9A-Za-z]+|av\d+)/i);if(m)key=m[1];}
          if(seen[key])return;seen[key]=1;
          var card=a.closest('[class*="card"],[class*="item"],li,article')||a;
          var img=card.querySelector('img')||a.querySelector('img');
          var cover=normUrl(img?(img.currentSrc||img.src||img.getAttribute('data-src')||''):'');
          var title='';
          if(isBili){
            var tEl=card.querySelector('.bili-video-card__info--tit,.bili-video-card__title,.title,h3,a[title]');
            title=(tEl&&(tEl.getAttribute('title')||tEl.innerText))||(a.getAttribute('title'))||(img&&img.alt)||(a.innerText)||'';
          }else{
            title=(img&&img.alt)||(a.getAttribute('title'))||(a.innerText)||'';
          }
          title=cleanTitle(title);
          if(!title||/^\d+(\.\d+)?万?$/.test(title))title=key;
          out.push({url:h,title:title.slice(0,60),cover:cover});
        });
        return JSON.stringify(out.slice(0,50));
        }catch(e){return '[]';}})();
    """
}
