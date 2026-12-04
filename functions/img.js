// Same-origin image proxy: source CDNs send no CORS headers, so browsers block direct fetches.
const MAX_BYTES = 20 * 1024 * 1024;

export async function onRequest(context) {
  const url = new URL(context.request.url);
  const raw = url.searchParams.get("u");
  if (!raw) return new Response("missing u", { status: 400 });

  let target;
  try {
    target = new URL(raw);
  } catch {
    return new Response("bad url", { status: 400 });
  }
  if (target.protocol !== "https:") return new Response("https only", { status: 400 });

  const upstream = await fetch(target.toString(), {
    headers: {
      // Source CDNs reject unknown user agents, so always present a browser identity.
      "user-agent":
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
      accept: "image/avif,image/webp,image/*,*/*;q=0.8",
    },
    cf: { cacheTtl: 86400, cacheEverything: true },
  });

  const type = upstream.headers.get("content-type") || "";
  if (!upstream.ok || !type.startsWith("image/")) {
    await upstream.body?.cancel();
    return new Response("upstream error", { status: 502 });
  }

  const rawLen = upstream.headers.get("content-length");
  const len = rawLen !== null ? Number(rawLen) : NaN;
  if (Number.isFinite(len) && len > MAX_BYTES) {
    await upstream.body?.cancel();
    return new Response("too large", { status: 413 });
  }

  const headers = {
    "content-type": type,
    "cache-control": "public, max-age=31536000, immutable",
    "cross-origin-resource-policy": "cross-origin",
    "access-control-allow-origin": "*",
  };

  if (Number.isFinite(len) && len > 0 && len <= MAX_BYTES) {
    return new Response(upstream.body, { status: 200, headers });
  }

  const body = await upstream.arrayBuffer();
  if (body.byteLength > MAX_BYTES) return new Response("too large", { status: 413 });

  return new Response(body, { status: 200, headers });
}