# PocketCode — Phases

Source: PRD v0.1 (12 Dec 2026). Tick a box only when the task builds and is checked.
Legend: `[x]` done · `[ ]` to do · `(P0/P1/P2)` PRD priority.

## M0 — Setup
- [x] Project folder, Gradle wrapper, version catalog (AGP 9.5.3, Kotlin 2.5.0, Compose BOM 2026.12.00)
- [x] Modules: `:protocol` (shared models), `:bridge` (Ktor server), `:app` (Android)
- [x] Research: OpenCode server API, existing Android clients, M3 guidance

## M1 — Core client
- [ ] Protocol: unified event envelope + client commands (PRD §11)
- [ ] Protocol: risk-tier classifier with a self-check test (FR-4.2)
- [ ] Bridge: pairing — one-time token, QR in terminal, device tokens (FR-1.1, P0)
- [ ] Bridge: bearer auth on every route, binds to LAN/Tailscale only (FR-1.2, §13)
- [ ] Bridge: OpenCode adapter — sessions CRUD, prompt, abort, models (FR-2.1, FR-2.4)
- [ ] Bridge: OpenCode SSE → unified events, WebSocket out, replay from last event id (FR-10.3)
- [ ] App: M3 theme (custom scheme + dynamic color), edge-to-edge
- [ ] App: pairing via `pocketcode://pair` link (QR from phone camera) or paste (FR-1.1)
- [ ] App: servers list with online/offline status (FR-1.3)
- [ ] App: sessions list — create, rename, delete (FR-2.1)
- [ ] App: chat — streaming Markdown, tool-call cards with status, interrupt (FR-2.2–2.4)
- [ ] App: model picker per session (FR-5.2)
- [ ] App: tokens stored with Android Keystore encryption (FR-5.7)
- [ ] App: auto-reconnect with resume from last event id (FR-10.3)
- [ ] App: notifications on done / blocked / error via foreground service (FR-10.1)

## M2 — Safety and diffs
- [ ] App: approval card shows full, wrapped command (FR-4.1)
- [ ] App: risk tiers — read one tap, write confirm, destructive hold + biometric (FR-4.2)
- [ ] App: approvals disabled with a reason when the link is stale (FR-4.3)
- [ ] App: unified diff viewer with word-level highlights (FR-3.1)
- [ ] Audit log of approvals (FR-4.4, P1)
- [ ] Per-project allow rules (FR-4.5, P1)

## M3 — Router
- [ ] Provider abstraction over OpenAI-compatible APIs (FR-5.1)
- [ ] Failover with cooldowns (FR-5.3)
- [ ] Quota dashboard (FR-5.4), compare mode (FR-5.5), free-tier allowlist (FR-5.6)

## M4 — Multi-agent
- [ ] ACP adapter, Claude Code adapter, Codex adapter
- [ ] Terminal tab over tmux + extra-key row (FR-9.1, FR-9.2)

## M5 — Knowledge
- [ ] Repo RAG with citations, session search (FR-6.x)
- [ ] MCP manager (FR-7.x)
- [ ] Screenshot attach and bug report (FR-8.x)

## M6 — Launch
- [ ] README, demo GIF, CI, F-Droid metadata, licences
