export async function onRequest(context) {
  const { request, env } = context;
  const url = new URL(request.url);

  // 边缘缓存 5 分钟：版本号不需要实时，省配额也稳
  const cache = caches.default;
  const cacheKey = new Request(`${url.origin}/__latest_cache__`, { method: "GET" });
  let cached = await cache.match(cacheKey);
  if (cached) {
    const res = new Response(cached.body, cached);
    res.headers.set("X-Cache", "HIT");
    return res;
  }

  const gh = await fetch(
    "https://api.github.com/repos/lao2010/HomeworkRadar/releases/latest",
    { headers: { "User-Agent": "homeworkradar-release-site", Accept: "application/vnd.github+json" } }
  );
  if (!gh.ok) {
    return new Response(JSON.stringify({ error: "github_api_error", status: gh.status }), {
      status: 502,
      headers: { "Content-Type": "application/json; charset=utf-8" },
    });
  }

  const rel = await gh.json();
  const asset = (rel.assets || []).find((a) => /release\.apk$/i.test(a.name)) || (rel.assets || [])[0];
  const payload = {
    tag: rel.tag_name,
    name: rel.name || rel.tag_name,
    publishedAt: rel.published_at,
    body: rel.body || "",
    apkName: asset ? asset.name : null,
    apkUrl: asset ? asset.browser_download_url : null,
    apkSize: asset ? asset.size : null,
    repo: "https://github.com/lao2010/HomeworkRadar",
  };

  const res = new Response(JSON.stringify(payload), {
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "public, s-maxage=300, stale-while-revalidate=600",
      "Access-Control-Allow-Origin": "*",
    },
  });
  context.waitUntil(cache.put(cacheKey, res.clone()));
  return res;
}
