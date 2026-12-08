// Same-origin image proxy: source CDNs send no CORS headers, so browsers block direct fetches.
const MAX_BYTES = 20 * 1024 * 1024;
const MAX_HOPS = 3;
// Single TTL for the edge cache and the client, so the two cannot disagree.
const CACHE_SECONDS = 86400;

// Private/loopback/link-local/CGNAT v4 ranges as [network, mask] pairs.
const BLOCKED_V4 = [
  [0x7f000000, 0xff000000], // 127/8
  [0x0a000000, 0xff000000], // 10/8
  [0xc0a80000, 0xffff0000], // 192.168/16
  [0xa9fe0000, 0xffff0000], // 169.254/16
  [0xac100000, 0xfff00000], // 172.16/12
  [0x64400000, 0xffc00000], // 100.64/10
  [0x00000000, 0xff000000], // 0.0.0.0/8
];

function isBlockedV4(host) {
  // The WHATWG URL parser canonicalises shorthand forms (127.1, 0x7f.1, 2130706433) before
  // hostname is read, so only dotted quads reach here.
  const parts = host.split(".");
  if (parts.length !== 4) return false;
  let n = 0;
  for (const part of parts) {
    if (!/^\d{1,3}$/.test(part)) return false;
    const octet = Number(part);
    if (octet > 255) return false;
    n = (n << 8) | octet;
  }
  // `>>> 0`: `&` yields a signed Int32, so networks at or above 0x80000000 (192.168/16,
  // 169.254/16, 172.16/12) would never equal their unsigned literals and slipped through.
  return BLOCKED_V4.some(([net, mask]) => ((n & mask) >>> 0) === net);
}

function isBlockedV6(addr) {
  if (addr === "::" || addr === "::1") return true;
  const first = parseInt(addr.split(":")[0], 16);
  if (!Number.isFinite(first)) return true; // unparseable form: refuse
  if ((first & 0xfe00) === 0xfc00) return true; // fc00::/7 unique-local
  if ((first & 0xffc0) === 0xfe80) return true; // fe80::/10 link-local
  if ((first & 0xffc0) === 0xfec0) return true; // fec0::/10 site-local
  return false;
}

// Rejects targets an open proxy must not reach; applied to every redirect hop, not just the first.
function isBlockedHost(hostname) {
  // A trailing dot is the same FQDN ("localhost." resolves to 127.0.0.1), so strip it first.
  const host = hostname.toLowerCase().replace(/\.$/, "");
  if (host === "localhost" || host === "metadata.google.internal") return true;
  if (host.endsWith(".local") || host.endsWith(".internal")) return true;
  if (!host.startsWith("[")) return isBlockedV4(host);

  const addr = host.slice(1, -1);
  const mapped = /^::ffff:(.+)$/.exec(addr);
  if (!mapped) return isBlockedV6(addr);

  const rest = mapped[1];
  if (rest.includes(".")) return isBlockedV4(rest);
  // Hex form of an IPv4-mapped address (e.g. ::ffff:7f00:1): its high 16 bits carry the v4 network.
  const high = parseInt(rest.split(":")[0], 16);
  if (!Number.isFinite(high)) return true;
  return BLOCKED_V4.some(([net, mask]) => (high & (mask >>> 16)) === (net >>> 16));
}

// Counts bytes while streaming and aborts the upstream as soon as the cap is exceeded.
function cappedStream(body, cap) {
  const reader = body.getReader();
  let total = 0;
  return new ReadableStream({
    async pull(controller) {
      const { done, value } = await reader.read();
      if (done) {
        controller.close();
        return;
      }
      total += value.byteLength;
      if (total > cap) {
        controller.error(new Error("response too large"));
        await reader.cancel();
        return;
      }
      controller.enqueue(value);
    },
    cancel(reason) {
      return reader.cancel(reason);
    },
  });
}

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
  if (isBlockedHost(target.hostname)) return new Response("blocked host", { status: 400 });

  const fetchOptions = {
    headers: {
      // Source CDNs reject unknown user agents, so always present a browser identity.
      "user-agent":
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
      accept: "image/avif,image/webp,image/*,*/*;q=0.8",
    },
    // Followed by hand so each hop's Location is re-validated.
    redirect: "manual",
    cf: { cacheTtl: CACHE_SECONDS, cacheEverything: true },
  };

  let current = target;
  let upstream;
  for (let hop = 0; ; hop++) {
    upstream = await fetch(current.toString(), fetchOptions);
    if (upstream.status < 300 || upstream.status > 399) break;

    await upstream.body?.cancel();
    if (hop >= MAX_HOPS) return new Response("too many redirects", { status: 502 });

    const location = upstream.headers.get("location");
    if (!location) return new Response("bad redirect", { status: 502 });
    let next;
    try {
      next = new URL(location, current);
    } catch {
      return new Response("bad redirect", { status: 502 });
    }
    if (next.protocol !== "https:" || isBlockedHost(next.hostname))
      return new Response("blocked redirect", { status: 400 });
    current = next;
  }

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
    "cache-control": `public, max-age=${CACHE_SECONDS}`,
    "cross-origin-resource-policy": "cross-origin",
    "access-control-allow-origin": "*",
  };

  if (!upstream.body) return new Response(null, { status: 200, headers });

  // Always counted: a body that under-reports its content-length must not stream unbounded, and
  // an honest huge one was already rejected above with a clean 413.
  return new Response(cappedStream(upstream.body, MAX_BYTES), { status: 200, headers });
}
