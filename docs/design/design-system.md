# Foundry OS design system (Android)

## Source of truth
`design/tokens/foundry.tokens.json` (W3C DTCG format), populated from `docs-by-gitwork/DESIGN.md` and `src/app/globals.css` on 2026-12-04. `scripts/generate-tokens.mjs` emits `FoundryTokens.kt`; `--check` fails CI if the generated file is stale. The same token file is meant to emit Swift (foundry-ios), CSS and C headers for embedded displays later; one emitter per target.

## What maps directly from Foundry
| Foundry | Android |
|---|---|
| Inter / DM Serif Display / JetBrains Mono | Bundled OFL fonts, `FoundryFonts` |
| `--surface-*`, `--text-*`, `--border-*`, `--brand-*`, semantic colours (light and dark) | `FoundryColors` light/dark |
| Spacing 4–64, radius 3/4/6/10/14 | `FoundrySpacing`, `FoundryRadius` |
| `widget-card` + `widget-header` (`01 // NAME`) | `WidgetCard`, `WidgetHeader` |
| `app-button` primary/secondary/tertiary/danger | `FoundryButton` |
| Badge recipe (4px, uppercase 11px) | `StatusBadge` with five tones |
| `widget-status-dot` | `StatusDot` |
| `widget-stat` | `StatDisplay` |
| In-app h1 (28px DM Serif) | `PageTitle` |

Material 3 is only an implementation layer: its colour scheme and type scale are derived from Foundry tokens. Wallpaper-based dynamic colour is off because it replaces the brand.

## OS extensions (PROVISIONAL, need design sign-off)
| Extension | Why | Status |
|---|---|---|
| 48dp minimum touch target | Android and WCAG 2.5.8. Web sizes stay visually; the hit area grows. | Provisional |
| `RecordControl` (round, becomes square when recording) | Universal record affordance. **Breaks the "full radius only for dots" rule on purpose.** | Needs decision |
| Sync-state vocabulary: On device / Queued / Uploading / Processing / Processed / Failed / Cancelled | Spec §09 requires distinct, honest states | Provisional |
| Motion durations 120 / 200 / 320 ms | No motion tokens exist in DESIGN.md | Provisional |
| Icons: Heroicons outline, solid for play, pause and stop (`FoundryIcons`) | The set Foundry's web app uses | Replaced the `01`–`05` marks in the bottom bar |
| Motion (`Motion.kt`): cards rise in, buttons give under a finger, sub-screens slide in and back out, the record button changes shape | Asked for. Uses the durations above | None of it runs when Android's "Remove animations" is on |
| `FoundryTopBar` | Back is always in the same place, at the top, whatever the scroll | New |

## Drift found in the Foundry source (not fixed here)
1. **Typefaces:** `DESIGN.md` overview names Geist + Lora; its own type table and `globals.css` use Inter + DM Serif Display. Android uses the code. Suggest updating the DESIGN.md overview.
2. **Dark mode:** `DESIGN.md` describes a navy shell (`#0F172A`); `globals.css` ships neutral near-black (`#0B0B0C`) with a navy-tinted brand surface. Android follows the code. **Decision needed** (blocker B5); changing it is a one-line token edit.
3. **Badges:** no `app-badge` class exists; DESIGN.md notes this. Android has a real `StatusBadge`, which could inform an `app-badge` in web.

## Accessibility built into components
- Every status has text, never colour alone.
- Widget headers are semantic headings; record control exposes role, label and state.
- Text uses `sp` and scales with system font size; layouts scroll rather than clip.
- Contrast: Foundry's text ramp on canvas passes AA (`#64748B` on `#FAFAF9` is about 4.6:1). `stone #94A3B8` fails AA for body text and is not used for text here, matching foundry-ios's finding.
- Android's "Remove animations" switches ours off too. Sliding a recording away also has a TalkBack action.
- Not yet done: TalkBack walkthrough on a device.

## Not yet designed
Sound and haptics language beyond a single long-press haptic on record; agent and intelligence-state visuals; empty/error illustrations; launcher home; round-display layouts.
