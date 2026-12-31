# HTTPS / capability / asset-fetch pipeline invariants

Do not "harden" these away in security passes — each one is how the official
Second Life viewer behaves, and breaking any of them breaks real grids.

## Capability URLs are opaque and verbatim

- The seed reply's capability URLs are used exactly as issued. Never rewrite
  scheme, host, or port, and never assume a `/cap` path. The only addition is
  `/?<type>_id=<uuid>` for ViewerAsset-style asset GETs.
- Mixed schemes in one session are normal: on Agni, sim caps are
  `https://simhost-*.agni.secondlife.io:12043/cap/<uuid>` while ViewerAsset
  is plain `http://asset-cdn.glb.agni.lindenlab.com` (Akamai CDN). That one
  official cleartext path is allowlisted in `Caps.fetchWithFeatures`
  (ViewerAsset + Linden Lab host) and in `network_security_config.xml`
  (that CDN host only). Dropping it kills sound/material/EEP on Second Life.
- On OpenSim, caps (and often login/seed) are plain `http://host:9000/CAPS/…`
  by default. Cleartext is therefore a **per-grid opt-in**
  (`Grid.allowCleartextCaps`, surfaced in the Add Custom Grid dialog; known
  OpenSim presets OSgrid/Kitely/Local default on, Agni/Aditi always strict).
  It is carried by the active grid's `EndpointPolicy`
  (`allowCleartextCaps`) and swapped per grid — never a global loosening.
  Use sites must check `endpointPolicy.requireHttpsOrLoopbackOrGridOptIn`,
  not the strict companion check, or retained caps get rejected when called.
- When cleartext caps are dropped, the user notice names the dropped caps
  (`SeedResult.droppedCleartextCaps`, names only, never URLs/tokens).

## TLS

- Default: chain + hostname verification, `MODERN_TLS` only.
- Self-signed OpenSim `https://` needs the official viewer's
  `NoVerifySSLCert` equivalent: per-grid opt-in `Grid.allowInsecureTls`
  (Add Custom Grid dialog), carried by `EndpointPolicy.allowInsecureTls`.
  Only then does `OkHttpViewerHttp` use its unverified client (chain and
  hostname skipped, matching the official viewer, which never checks
  hostname). Never make this global or default.

## Redirects

- GET redirects preserve headers, including `Range`/`Accept`.
  `https -> http` downgrade is followed only for a cleartext-opted-in grid
  or a GET to Linden Lab hosts (the ViewerAsset CDN path); otherwise blocked.
- POST (cap) redirects: body is preserved on 307/308 and on same-host
  301/302/303 (incl. http -> https proxy upgrades). A cap POST must never
  silently become a bodyless GET; cross-host 301/302/303 POST redirects are
  an error so the caller can retry the original URL.

## Failure tombstones and cache poisoning

- Failure tombstones (`BoundedFailureCache`) expire after a cooldown
  (30 s, doubling per attempt, 300 s cap — same shape as mesh downloads).
  They must never be permanent: one transient failure must not grey an
  asset for the whole session. Region re-entry (cache clear) also retries.
- Mesh/texture HTTP 404/410 cool down like other failures, and
  `forceRetry` always bypasses. Do not reintroduce permanent 404/410.
- Raw bytes are disk-cached only after successful decode
  (`CapabilityAssetCache`), and decode failure evicts RAM/disk raw entries
  (mesh via `CapabilityAssetCache.evict`, texture via
  `TextureFetcher.evictRawAfterDecodeFailure`) so poisoned bytes are never
  re-served. A disk-sourced decode failure evicts and refetches once.

## Range fetching

1. Mesh (implemented in `MeshSliceDownloader` / `MeshFetcher`): header-first
   `Range: bytes=0-4095` GET (`Accept: application/vnd.ll.mesh`), parse the
   LLSD header for LOD/skin offsets+sizes (never requesting `physics_convex` or
   `physics_mesh`), then byte-range GETs per slice (combining contiguous LOD +
   `skin` ranges). Tolerates 200-instead-of-206 (full body), missing
   `Content-Range`, 416 (header eviction + full-GET fallback), 404/410
   temporary cooldowns, and 503 + `Retry-After`. Validated headers and slices
   are persisted under separate `DiskByteCache` keys (`mesh_hdr_<uuid>`,
   `mesh_slice_<uuid>_<lod>`, `mesh_slice_<uuid>_skin`) via atomic
   write-temp-then-rename with no persistent negative caching.
2. Texture (implemented in `TextureFetcher` / `TextureHttpTransport`):
   discard-level-sized Range GETs (`Accept: image/x-j2c`) sized via `J2kHeader`
   SIZ/COD discard-level byte budgets for preview mips and distance-capped
   fetches, with priority-ordered `httpGate` lanes (`AVATAR`, `NEAR_WORLD`,
   `FAR_WORLD`, `PRELOAD`) and in-flight priority promotion. Continuation
   ranges use the official offset-overlap rule (`requestedOffset - 1` /
   `size + 1`) to avoid `416` or full-body replies when services omit
   `Content-Range` on `206`, switching to open-ended `Range` past the 32 MB
   heuristic. Tolerates `200 OK` full-body fallbacks, missing `Content-Range`,
   `416` (partial eviction + full-GET fallback), `404`/`410` expiring
   cooldowns, and `503` + `Retry-After`. Partial prefixes are persisted in
   `DiskByteCache` keyed by `(uuid, "texture")` with prefix metadata via atomic
   write-temp-then-rename and evicted on decode failure.
3. Transport must keep preserving `Range` across redirects (done) and handle
   partial bodies in the disk cache keyed by (uuid, type), write-temp-then-
   rename, with no persistent negative caching.
