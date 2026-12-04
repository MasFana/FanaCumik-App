// Same-origin proxy for https://api.fmo.qzz.io — the upstream sends no CORS headers.
const UPSTREAM = "https://api.fmo.qzz.io";

export async function onRequest(context) {
  const url = new URL(context.request.url);
  const rest = url.pathname.replace(/^\/api\/?/, "");
  const target = new URL(`${UPSTREAM}/${rest}`);
  target.search = url.search;

  const method = context.request.method;
  const hasBody = method !== "GET" && method !== "HEAD";
  const upstreamHeaders = {
    "user-agent": context.request.headers.get("user-agent") || "FanaCumik-Web/1.0",
    accept: "application/json",
  };
  const clientCacheControl = context.request.headers.get("cache-control");
  if (clientCacheControl) upstreamHeaders["cache-control"] = clientCacheControl;
  const ifNoneMatch = context.request.headers.get("if-none-match");
  if (ifNoneMatch) upstreamHeaders["if-none-match"] = ifNoneMatch;
  const contentType = hasBody ? context.request.headers.get("content-type") : null;
  if (contentType) upstreamHeaders["content-type"] = contentType;

  const bypassEdgeCache = /\bno-cache\b|\bno-store\b/i.test(clientCacheControl || "");
  const upstream = await fetch(target.toString(), {
    method,
    headers: upstreamHeaders,
    body: hasBody ? context.request.body : undefined,
    cf: bypassEdgeCache || hasBody ? { cacheTtl: 0 } : { cacheTtl: 60, cacheEverything: true },
  });

  const headers = {
    "content-type": upstream.headers.get("content-type") || "application/json",
    "access-control-allow-origin": "*",
  };
  const upstreamCacheControl = upstream.headers.get("cache-control");
  if (upstreamCacheControl) {
    headers["cache-control"] = upstreamCacheControl;
  } else if (upstream.status === 200) {
    headers["cache-control"] = "public, max-age=60";
  } else if (upstream.status !== 304) {
    headers["cache-control"] = "no-store";
  }
  const etag = upstream.headers.get("etag");
  if (etag) headers["etag"] = etag;
  const age = upstream.headers.get("age");
  if (age) headers["age"] = age;

  return new Response(upstream.body, {
    status: upstream.status,
    headers,
  });
}