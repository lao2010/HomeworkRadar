// /download —— 永远 302 到最新 Release 的 APK；/download/debug 跳 debug 包
export async function onRequest(context) {
  const url = new URL(context.request.url);
  const wantDebug = url.pathname.endsWith("/debug");

  const gh = await fetch(
    "https://api.github.com/repos/lao2010/HomeworkRadar/releases/latest",
    { headers: { "User-Agent": "homeworkradar-release-site", Accept: "application/vnd.github+json" } }
  );
  if (!gh.ok) {
    return Response.redirect(`${url.origin}/`, 302);
  }
  const rel = await gh.json();
  const assets = rel.assets || [];
  const asset = wantDebug
    ? assets.find((a) => /debug\.apk$/i.test(a.name))
    : assets.find((a) => /release\.apk$/i.test(a.name)) || assets[0];

  if (!asset) {
    return Response.redirect(`${url.origin}/`, 302);
  }
  return Response.redirect(asset.browser_download_url, 302);
}
