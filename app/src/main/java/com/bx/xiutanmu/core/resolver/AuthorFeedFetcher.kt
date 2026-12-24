package com.bx.xiutanmu.core.resolver

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 作者主页批量拉取：前置短链 302 预解析（遵守 NetworkGuard SSRF 防护）+ 通道 A（yt-dlp）+ 通道 B 判定。
 */
object AuthorFeedFetcher {

    /** 跟随 v.douyin.com / b23.tv / t.co 等短链 302 跳转，返回最终公网 URL */
    suspend fun resolveShortUrl(http: OkHttpClient, rawUrl: String): String = withContext(Dispatchers.IO) {
        val clean = LinkResolver.extractFirstUrl(rawUrl) ?: rawUrl.trim()
        runCatching {
            val req = Request.Builder()
                .url(clean)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                resp.request.url.toString()
            }
        }.getOrDefault(clean)
    }

    fun isDouyinOrJsHeavy(url: String): Boolean {
        val l = url.lowercase()
        return l.contains("douyin.com") || l.contains("iesdouyin.com") || l.contains("xiaohongshu.com")
    }

    /** 通道 A：yt-dlp 分页拉取元数据 */
    suspend fun fetchViaChannelA(
        context: Context,
        resolvedUrl: String,
        start: Int = 1,
        end: Int = 25,
    ): Result<List<AuthorWorkItem>> = withContext(Dispatchers.IO) {
        YtDlpBridge.fetchPlaylistMetadata(context, resolvedUrl, start, end)
    }

    /** 通道 B：在可见 WebView 渲染后提取当前页可见作品（标题、封面、链接）的只读 JS */
    const val CHANNEL_B_DOM_JS = """
        (function(){try{
        var out=[];var seen={};
        document.querySelectorAll('a[href]').forEach(function(a){
          var h=a.href||'';
          if(!h||seen[h])return;
          if(!/(\/video\/|\/note\/|\/BV|watch\?v=|aweme_id=)/i.test(h))return;
          seen[h]=1;
          var img=a.querySelector('img');
          var cover=img?(img.currentSrc||img.src||''):'';
          var title=(a.innerText||a.getAttribute('title')||(img&&img.alt)||'').trim().replace(/\s+/g,' ');
          if(!title)title=h;
          out.push({url:h,title:title.slice(0,60),cover:cover});
        });
        return JSON.stringify(out.slice(0,40));
        }catch(e){return '[]';}})();
    """
}
