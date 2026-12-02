// Same-origin proxy for https://api.fmo.qzz.io — the upstream sends no CORS headers.
const UPSTREAM = "https://api.fmo.qzz.io";

export async function onRequest(context) {
  const url = new URL(context.request.url);
  const rest = url.pathname.replace(/^\/api\/?/, "");
  const target = new URL(`${UPSTREAM}/${rest}`);
  target.search = url.search;

  const upstream = await fetch(target.toString(), {
    method: context.request.method,
    headers: {
      "user-agent": context.request.headers.get("user-agent") || "FanaCumik-Web/1.0",
      accept: "application/json",
    },
    cf: { cacheTtl: 60, cacheEverything: true },
  });

  return new Response(upstream.body, {
    status: upstream.status,
    headers: {
      "content-type": upstream.headers.get("content-type") || "application/json",
      "cache-control": upstream.ok ? "public, max-age=60" : "no-store",
      "access-control-allow-origin": "*",
    },
  });
}