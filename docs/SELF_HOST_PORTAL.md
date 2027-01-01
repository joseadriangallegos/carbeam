# Self-Hosting Your CarBeam Web Portal (Free on Cloudflare Pages)

CarBeam needs a tiny HTTPS web portal to serve the browser client (`web-client/`) and exchange ~2 KB WebRTC pairing/SDP messages (`functions/api/signal.js`).

**Good news:**
- **100% free** on Cloudflare Pages (no credit card required).
- **No custom domain required** — Cloudflare automatically gives you a valid HTTPS URL like `https://my-carbeam.pages.dev` (you can optionally attach your own domain later).
- **Zero video/audio bandwidth** passes through Cloudflare — your video, audio, and touch go **directly P2P** between your phone and your car!

---

## Step 1 — Fork This Repository

1. Click **Fork** at the top-right of this GitHub repository to create a copy in your own GitHub account.

---

## Step 2 — Deploy on Cloudflare Pages (2 Minutes)

1. Sign up or log in to [Cloudflare Dashboard](https://dash.cloudflare.com/) (free plan, no credit card needed).
2. In the left sidebar, go to **Compute (Workers & Pages)** → **Create** → switch to the **Pages** tab → **Connect to Git**.
3. Authorize GitHub and select your forked **`carbeam`** repository.
4. Configure the build settings **exactly** as follows:
   - **Project name:** e.g. `my-carbeam` *(this becomes `https://my-carbeam.pages.dev`)*
   - **Production branch:** `main`
   - **Framework preset:** `None`
   - **Build command:** *(leave completely empty)*
   - **Build output directory:** `web-client`
5. Click **Save and Deploy**. In ~20 seconds your portal is live at `https://my-carbeam.pages.dev`!

---

## Step 3 — Create & Bind the `SIGNAL_KV` Namespace (Required)

The signaling function (`functions/api/signal.js`) stores 60-second ephemeral pairing codes and WebRTC SDP offers in Cloudflare KV.

1. In the Cloudflare left sidebar, go to **Storage & Databases → KV** → click **Create a namespace**.
2. Name it **`SIGNAL_KV`** and click **Add**.
3. Go back to **Workers & Pages → `my-carbeam` → Settings → Bindings** (or **Functions → KV namespace bindings**).
4. Click **Add** → **KV namespace**:
   - **Variable name:** `SIGNAL_KV` *(must match exact uppercase spelling!)*
   - **KV namespace:** select the `SIGNAL_KV` namespace you just created.
   - Save.
5. **Important:** Go to **Deployments**, click the `⋮` menu on your latest deployment, and click **Retry deployment** so Cloudflare activates the new `SIGNAL_KV` binding.

---

## Step 4 — Enter Your Portal URL in the CarBeam Android App

1. Open **CarBeam** on your Android phone → **⚙ Settings**.
2. Tap the **Web portal (tap to edit)** box.
3. Paste your Cloudflare Pages URL (e.g. `https://my-carbeam.pages.dev`) and tap **Save**.
4. Tap **New Code**, open `https://my-carbeam.pages.dev` in your car/tablet browser, and enter the 6-character pairing code!

---

## Optional: Using Your Own Custom Domain

If you prefer a short memorable URL like `https://carbeam.yourdomain.com`:
1. Go to **Workers & Pages → `my-carbeam` → Custom domains → Set up a custom domain**.
2. Enter `carbeam.yourdomain.com` and follow Cloudflare's automatic DNS CNAME prompt.
3. Update the **Portal URL** inside **CarBeam → ⚙ Settings** to `https://carbeam.yourdomain.com`.

---

## Optional: TURNS `:443` Relay (Only Required for Non-Rooted Tesla)

- **iPad / PC / Tablet (with or without root):** Always connects directly over **Pure LAN P2P** — **no TURN server needed**.
- **Tesla WITH Root (Magisk):** CarBeam automatically enables **Pure Local LAN P2P (`● LIVE · LAN`)** directly over the phone's Hotspot — **no TURN server needed** and **zero cellular data used for video/audio**.
- **Tesla WITHOUT Root:** Tesla's browser blocks direct connections to private RFC1918 Hotspot IPs (`192.168.x.x` / `10.x.x.x`), so you **must** configure a TURN relay over TLS port `443` by adding environment variables under **Settings → Environment variables**:
  - **Self-hosted `coturn`:** `COTURN_HOST` (`turn.yourdomain.com`), `COTURN_SECRET` (`<static-auth-secret>`), and optionally `COTURN_TLS_PORT` (`443`).
  - **Or Cloudflare Calls TURN:** `TURN_KEY_ID` and `TURN_API_TOKEN`.
- Retry the deployment once after adding environment variables.

---

## Troubleshooting

- **"SIGNAL_KV binding not configured"**: You forgot Step 3.5 (*Retry deployment* after adding the `SIGNAL_KV` binding) or misspelled `SIGNAL_KV`.
- **Stuck on `ICE:checking` in Tesla**: Make sure the Tesla is connected to your phone's Wi-Fi Hotspot AND **"Remain connected in Drive"** is checked in the Tesla's Wi-Fi settings for that Hotspot.
