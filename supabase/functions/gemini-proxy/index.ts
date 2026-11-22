// FreshTrack Gemini proxy (Supabase Edge Function).
//
// The Android app sends the same JSON it would send to Google, plus the signed-in user's
// Supabase token. This function checks the user, then forwards the request to Gemini using a
// key kept as a Supabase secret, so the key is never inside the APK.
//
// Deploy with verify_jwt ON (the default). Secrets to set: GEMINI_API_KEY (required) and
// ALLOWED_MODELS (optional, comma-separated).

const GEMINI_KEY = Deno.env.get("GEMINI_API_KEY") ?? "";
const ALLOWED_MODELS = new Set(
  (Deno.env.get("ALLOWED_MODELS") ?? "gemini-3.1-flash-lite,gemini-3.5-flash-lite")
    .split(",")
    .map((m) => m.trim())
    .filter(Boolean),
);

const MAX_BODY_BYTES = 6_000_000; // a 2048px JPEG as base64 is well under this
const UPSTREAM_TIMEOUT_MS = 50_000;

// Per-user limit: at most RATE_LIMIT_MAX requests per RATE_LIMIT_WINDOW_MS.
// Kept in memory, so it is a simple safeguard for the free quota, not a strict guarantee
// (a fresh function instance starts counting again).
const RATE_LIMIT_MAX = Number(Deno.env.get("RATE_LIMIT_MAX") ?? "30");
const RATE_LIMIT_WINDOW_MS = 60_000;
const recentCalls = new Map<string, number[]>();

/** Returns seconds to wait if this user is over the limit, otherwise 0. */
function overLimit(userId: string): number {
  const now = Date.now();
  const calls = (recentCalls.get(userId) ?? []).filter((t) => now - t < RATE_LIMIT_WINDOW_MS);
  if (calls.length >= RATE_LIMIT_MAX) {
    recentCalls.set(userId, calls);
    return Math.ceil((RATE_LIMIT_WINDOW_MS - (now - calls[0])) / 1000);
  }
  calls.push(now);
  recentCalls.set(userId, calls);
  return 0;
}

function json(status: number, message: string): Response {
  return new Response(JSON.stringify({ error: { message } }), {
    status,
    headers: { "content-type": "application/json" },
  });
}

/** The platform has already verified the signature; this only reads the claims. */
function claimsOf(req: Request): { role?: string; sub?: string } | null {
  const header = req.headers.get("authorization") ?? "";
  const token = header.startsWith("Bearer ") ? header.slice(7) : "";
  const payload = token.split(".")[1];
  if (!payload) return null;
  try {
    const b64 = payload.replace(/-/g, "+").replace(/_/g, "/");
    return JSON.parse(atob(b64 + "=".repeat((4 - (b64.length % 4)) % 4)));
  } catch {
    return null;
  }
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") return json(405, "Use POST.");
  if (!GEMINI_KEY) return json(500, "The AI service is not set up.");

  // Only signed-in users. The public anon key is also a valid JWT, so check the role too.
  const claims = claimsOf(req);
  if (!claims || claims.role !== "authenticated" || !claims.sub) {
    return json(401, "Please log in to use AI features.");
  }

  const wait = overLimit(claims.sub);
  if (wait > 0) {
    return new Response(
      JSON.stringify({ error: { message: "Too many AI requests. Please wait a moment." } }),
      {
        status: 429,
        headers: { "content-type": "application/json", "retry-after": String(wait) },
      },
    );
  }

  // Accept only generateContent for an allowed model: /.../v1beta/models/<model>:generateContent
  const match = new URL(req.url).pathname.match(
    /\/v1beta\/models\/([A-Za-z0-9._-]+):generateContent$/,
  );
  if (!match) return json(400, "Unsupported request.");
  const model = match[1];
  if (!ALLOWED_MODELS.has(model)) return json(400, "That model is not allowed.");

  const body = await req.text();
  if (body.length > MAX_BODY_BYTES) return json(413, "The request is too large.");

  try {
    const upstream = await fetch(
      `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`,
      {
        method: "POST",
        headers: { "content-type": "application/json", "x-goog-api-key": GEMINI_KEY },
        body,
        signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS),
      },
    );

    // Pass Gemini's answer (and its status, e.g. 429) straight back to the app.
    return new Response(upstream.body, {
      status: upstream.status,
      headers: { "content-type": "application/json" },
    });
  } catch (_e) {
    return json(504, "The AI service did not answer in time.");
  }
});