# Plop Brand Guide

**Direction:** Pond Courier — **Koi & Lotus** palette · **Soft Pond** surfaces · **Folder Peek** logo · **Homelab Zine** typography.

Plop is a two-way Start9 dropbox where you drop files onto the lilypad and local agents hop finished work right back. The visual identity blends a cozy, unmistakable mascot with calm warm surfaces and pragmatic DIY-manual typography.

---

## Assets

| File | Dimensions / ViewBox | Use |
| :--- | :--- | :--- |
| `brand/logo.svg` | `64 × 64` | Transparent standalone Folder Peek mark for app headers, README, and docs. |
| `brand/icon.svg` | `128 × 128` | Rounded Start9 marketplace / home-screen app icon tile (`#FDF8F1` base, `#DDD0BE` border). |
| `brand/favicon.svg` | `32 × 32` | Simplified high-contrast mark tuned for `16 × 16` browser tabs. |
| `brand/logo-lockup.svg` | `212 × 64` | Horizontal mark + lowercase `plop` wordmark (`Rubik`, 700, `-0.02em`). |
| `brand/tokens.css` | — | Drop-in `:root` CSS custom properties for colors, radii, shadows, and fonts. |

---

## Color Palette — Koi & Lotus (Warm Light)

| Token | Hex | Role |
| :--- | :--- | :--- |
| `--plop-canvas` | `#FDF8F1` | Page backdrop (warm lotus cream). |
| `--plop-surface` | `#FFFFFF` | Outbox/inbox cards, modals, and list containers. |
| `--plop-well` | `#F5EBDD` | Recessed drop zones, code pills, and subtle chip fills. |
| `--plop-ink` | `#1D2D27` | Primary text and logo outlines (deep pine-slate). |
| `--plop-muted` | `#606F68` | Secondary metadata, timestamps, and helper copy. |
| `--plop-primary` | `#2E9E5B` | Matcha frog primary actions (`#25854B` hover, `#FFFFFF` text). |
| `--plop-secondary` | `#F97316` | Koi tangerine folder & Pick Up highlights (`#EA580C` hover, `#FFFFFF` text). |
| `--plop-accent` | `#0D9488` | Pond teal water ripples, agent tags, and subtle links (`#FFFFFF` text). |
| `--plop-success-bg` / `-fg` | `#CCFBF1` / `#115E59` | Agent listening badges and collected/picked-up pills. |
| `--plop-warning-bg` / `-fg` | `#FFEDD5` / `#9A3412` | Queued / waiting-for-agent states. |
| `--plop-border` | `#DDD0BE` | Soft Pond hairline borders (`1.5px`). |

---

## Surface Style — Soft Pond

- **Borders:** `1.5px solid var(--plop-border)` — avoid heavy hard outlines on UI chrome so the mascot's dark ink outline stays the focal point.
- **Radii:** Containers `20px`, cards and list items `14px`, buttons and status pills `9999px`.
- **Elevation:**
  - Stage / modal: `0 14px 32px -12px rgba(21, 50, 38, 0.14), 0 2px 8px rgba(21, 50, 38, 0.05)`
  - Card / panel: `0 4px 14px -6px rgba(21, 50, 38, 0.08)`
- **Drop zones:** `2px dashed var(--plop-primary)` over `var(--plop-well)`.

---

## Typography — Homelab Zine

| Role | Font | Weights | Package | Notes |
| :--- | :--- | :--- | :--- | :--- |
| Display / Wordmark | `Rubik` | `600, 700` | `@fontsource/rubik` | Letter-spacing `-0.02em`. |
| Body / UI | `DM Sans` | `400, 500, 600` | `@fontsource/dm-sans` | Clean, calm readability in file lists. |
| Mono / Paths | `Space Mono` | `400, 700` | `@fontsource/space-mono` | Filenames, `.onion` URLs, agent handles. *(Note: Space Mono ships `400` and `700` only.)* |

For Start9 / offline-first deployments, prefer bundling `@fontsource/*` packages directly instead of linking to external font CDNs:

```sh
npm install @fontsource/rubik @fontsource/dm-sans @fontsource/space-mono
```

---

## Voice & Micro-Copy

Keep copy playful, concise, and clear — never cutesy at the expense of knowing where a file went:

- **Header tagline:** *"Toss work into the pond. Agents hop it right back."*
- **Idle status pill:** *"Pond quiet · 2 agents perched"*
- **Outbox heading:** *"Plop into the Pond →"*
- **Queued file status:** *"Floating on pad"* → *"Grabbed by agent"*
- **Inbox heading:** *"← Fresh on the Lilypad"*
- **Collect button:** *"Pick Up"* → *"Picked up ✓"*
