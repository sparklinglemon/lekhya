---
name: Lekhya
description: A calm, dark, offline ledger of the money your bank SMS alerts describe.
colors:
  moonlight-lavender: "#BCC2FF"
  on-lavender: "#12142E"
  lavender-wash: "#1D1E2B"
  on-lavender-wash: "#D6D9FF"
  lavender-tile: "#1F2033"
  money-in-green: "#81C784"
  error-rose: "#FFB4AB"
  night-page: "#0C0C0F"
  night-panel: "#16161B"
  night-raised: "#1B1B21"
  night-raised-2: "#26262E"
  night-field: "#111114"
  line-divider: "#1F1F26"
  line-border: "#24242C"
  line-outline: "#2C2C35"
  line-outline-strong: "#33333D"
  line-dashed: "#3A3A46"
  line-chevron: "#4A4A55"
  line-dim: "#5C5C68"
  text-primary: "#F4F4F6"
  text-secondary: "#C9C9D3"
  text-tertiary: "#A4A4B0"
  text-quaternary: "#858591"
  text-off: "#6C6C78"
  snack-light: "#E9E9F0"
  on-snack: "#16161B"
  snack-action-indigo: "#3F4AA8"
typography:
  display-large:
    fontFamily: "Space Grotesk"
    fontSize: "50sp"
    fontWeight: 500
    lineHeight: "56sp"
    letterSpacing: "-0.04em"
    fontFeature: "tnum"
  display-medium:
    fontFamily: "Space Grotesk"
    fontSize: "40sp"
    fontWeight: 500
    lineHeight: "44sp"
    letterSpacing: "-0.0375em"
    fontFeature: "tnum"
  display-small:
    fontFamily: "Space Grotesk"
    fontSize: "32sp"
    fontWeight: 500
    lineHeight: "38sp"
    letterSpacing: "-0.03125em"
    fontFeature: "tnum"
  amount-card:
    fontFamily: "Space Grotesk"
    fontSize: "22sp"
    fontWeight: 500
    lineHeight: "26sp"
    letterSpacing: "-0.018em"
    fontFeature: "tnum"
  headline-large:
    fontFamily: "DM Sans"
    fontSize: "26sp"
    fontWeight: 600
    lineHeight: "35sp"
  headline-medium:
    fontFamily: "DM Sans"
    fontSize: "22sp"
    fontWeight: 600
    lineHeight: "30sp"
  title-large:
    fontFamily: "DM Sans"
    fontSize: "18sp"
    fontWeight: 600
    lineHeight: "24sp"
  title-medium:
    fontFamily: "DM Sans"
    fontSize: "16sp"
    fontWeight: 600
    lineHeight: "22sp"
  title-small:
    fontFamily: "DM Sans"
    fontSize: "15sp"
    fontWeight: 600
    lineHeight: "20sp"
  body-large:
    fontFamily: "DM Sans"
    fontSize: "15sp"
    fontWeight: 500
    lineHeight: "20sp"
  body-medium:
    fontFamily: "DM Sans"
    fontSize: "13.5sp"
    fontWeight: 400
    lineHeight: "19sp"
  body-small:
    fontFamily: "DM Sans"
    fontSize: "12sp"
    fontWeight: 400
    lineHeight: "16sp"
  label-large:
    fontFamily: "DM Sans"
    fontSize: "14sp"
    fontWeight: 600
    lineHeight: "19sp"
  label-medium:
    fontFamily: "DM Sans"
    fontSize: "12.5sp"
    fontWeight: 500
    lineHeight: "17sp"
  label-small:
    fontFamily: "DM Sans"
    fontSize: "11sp"
    fontWeight: 600
    lineHeight: "15sp"
    letterSpacing: "0.11em"
rounded:
  xs: "8dp"
  sm: "12dp"
  tray: "14dp"
  md: "16dp"
  lg: "20dp"
  xl: "28dp"
  pill: "50%"
spacing:
  hairline: "1dp"
  xxs: "2dp"
  xs: "4dp"
  sm: "6dp"
  md: "8dp"
  lg: "12dp"
  card-x: "14dp"
  page-x: "16dp"
  xl: "24dp"
  xxl: "32dp"
components:
  button-accent:
    backgroundColor: "{colors.moonlight-lavender}"
    textColor: "{colors.on-lavender}"
    typography: "{typography.label-large}"
    rounded: "{rounded.pill}"
    padding: "0 12dp"
    height: "32dp"
  button-accent-large:
    backgroundColor: "{colors.moonlight-lavender}"
    textColor: "{colors.on-lavender}"
    typography: "{typography.label-large}"
    rounded: "{rounded.pill}"
    padding: "0 18dp"
    height: "48dp"
  button-raised:
    backgroundColor: "{colors.night-raised-2}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.pill}"
    padding: "0 12dp"
    height: "32dp"
  button-outlined:
    textColor: "{colors.text-secondary}"
    rounded: "{rounded.pill}"
    padding: "0 12dp"
    height: "32dp"
  button-dashed-add:
    textColor: "{colors.moonlight-lavender}"
    rounded: "{rounded.pill}"
    padding: "0 12dp"
    height: "32dp"
  filter-chip:
    textColor: "{colors.text-secondary}"
    rounded: "{rounded.pill}"
    padding: "0 14dp"
    height: "34dp"
  filter-chip-selected:
    backgroundColor: "{colors.moonlight-lavender}"
    textColor: "{colors.on-lavender}"
    rounded: "{rounded.pill}"
    padding: "0 14dp"
    height: "34dp"
  month-pill:
    backgroundColor: "{colors.night-raised}"
    textColor: "{colors.text-tertiary}"
    rounded: "{rounded.pill}"
    padding: "0 14dp"
    height: "32dp"
  month-pill-selected:
    backgroundColor: "{colors.text-primary}"
    textColor: "{colors.night-page}"
    rounded: "{rounded.pill}"
    padding: "0 14dp"
    height: "32dp"
  category-pill:
    textColor: "{colors.text-secondary}"
    rounded: "{rounded.pill}"
    padding: "0 10dp 0 8dp"
    height: "28dp"
  panel:
    backgroundColor: "{colors.night-panel}"
    rounded: "{rounded.lg}"
    padding: "4dp 0"
  payment-card:
    backgroundColor: "{colors.night-panel}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.md}"
    padding: "12dp 14dp"
  payment-card-selected:
    backgroundColor: "{colors.lavender-wash}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.md}"
    padding: "12dp 14dp"
  segmented-tray:
    backgroundColor: "{colors.night-panel}"
    rounded: "{rounded.tray}"
    padding: "4dp"
  segmented-option-selected:
    backgroundColor: "{colors.night-raised-2}"
    textColor: "{colors.text-primary}"
    rounded: "10dp"
    height: "36dp"
  nav-tray:
    backgroundColor: "{colors.night-raised}"
    rounded: "{rounded.xl}"
    padding: "5dp"
  nav-tab-active:
    backgroundColor: "{colors.moonlight-lavender}"
    textColor: "{colors.on-lavender}"
    typography: "{typography.label-large}"
    rounded: "{rounded.pill}"
    padding: "0 18dp 0 14dp"
    height: "44dp"
  top-bar:
    backgroundColor: "{colors.night-page}"
    textColor: "{colors.text-primary}"
    typography: "{typography.title-medium}"
    height: "56dp"
  snackbar:
    backgroundColor: "{colors.snack-light}"
    textColor: "{colors.on-snack}"
    rounded: "{rounded.tray}"
---

# Design System: Lekhya

## Overview

**Creative North Star: "The Night Ledger"**

Lekhya is a book of accounts read after dark. The page is near black, panels sit one quiet step above it, and the numbers are the brightest thing on the screen. Everything else (labels, dates, payees, outlines) steps down through a narrow ladder of greys so the amount always leads. One colour, Moonlight Lavender, marks intent: the main action, the selected filter, the active tab. Green marks money coming in. Nothing else is coloured except a payment's own category and bank.

The system is built on Material 3 and themed through it. Navigation, Back, sheets, dialogs and snackbars behave as an Android user expects; the brand lives in the dark tonal palette, the pill and rounded-card silhouettes, and the pairing of Space Grotesk figures with DM Sans text. Density is moderate: a payment card carries payee, date, amount, an optional note, a category pill and an optional dashed description tab, and still reads in one glance.

Controls are calm but tactile. Outlines are a hairline, fills are tonal, and there are no shadows, yet every chip, pill and card answers a touch with a colour glide and a ripple. It must never look like a cluttered bank app (banners, promos, red and green everywhere), never like gamified fintech (streaks, confetti, badges, bright gradients, mascots), and never like untinted stock Material 3.

**Key Characteristics:**
- Dark only: near-black page (#0C0C0F), panels one tonal step up.
- Amounts in Space Grotesk with tabular figures; all other text in DM Sans.
- One accent, Moonlight Lavender, reserved for intent and selection.
- Flat: depth comes from tonal steps and 1dp outlines, never shadows.
- Pills for actions and chips, 16-20dp rounded cards for content.

## Colors

A near-monochrome night palette with one cool lavender accent and one green for money in.

### Primary
- **Moonlight Lavender** (moonlight-lavender): the main action button, selected filter chips, the active bottom tab, the switch track when on, the tab underline and the dashed "add" button's text. Text on it is the deep **On-Lavender** ink (on-lavender).
- **Lavender Wash** (lavender-wash) with **On-Lavender Wash** text (on-lavender-wash): a selected payment card's fill and primary containers. **Lavender Tile** (lavender-tile) holds tertiary containers.

### Secondary
- **Money-In Green** (money-in-green): money received. It colours the Money in total and its bars on Home, and credit amounts in lists.

### Tertiary
- **Error Rose** (error-rose): failure text, such as a failed inbox scan. Used rarely.

### Neutral
- **Night Page** (night-page): every screen's background, the top bar and the bottom bar.
- **Night Panel** (night-panel): panels, payment cards, sheets, the segmented tray.
- **Night Raised** (night-raised) and **Night Raised 2** (night-raised-2): one and two steps above a panel: unselected month pills, the navigation tray, the raised button, the selected segment.
- **Night Field** (night-field): text field backgrounds, a step below the page.
- **Line ladder**: Divider (line-divider) between panel rows; Border (line-border) around cards; Outline (line-outline) around tiles and pills; Outline Strong (line-outline-strong) on outlined buttons and unselected chips; Dashed (line-dashed) for "add" and description tabs; Chevron (line-chevron) and Dim (line-dim) for disclosure marks and the off switch.
- **Text ladder**: Primary (text-primary) for amounts and titles; Secondary (text-secondary) for chip and pill labels; Tertiary (text-tertiary) for payees and supporting text; Quaternary (text-quaternary) for dates, captions and section labels; Off (text-off) for disabled text.

**The Readable Floor Rule.** Every readable text colour holds at least 4.5:1 on the surface it sits on, the selected card's Lavender Wash included. Text Quaternary is the dimmest readable grey; Text Off is for disabled text only.
- **Snackbar**: Snack Light (snack-light) with On-Snack ink and the Snack Action Indigo (snack-action-indigo) action. The one light surface in the app, so feedback stands out.

Category colours (Food, Groceries, Shopping and so on) and bank brand colours are data, not theme tokens. They tint only that category's glyph and that bank's small round mark.

### Named Rules
**The One Voice Rule.** Moonlight Lavender means "this is the action" or "this is selected". Never use it for decoration, headings or amounts.

**The Quiet Debit Rule.** Spending amounts stay neutral (text-primary). Money-In Green marks credits and Money in totals. Never colour spending red.

**The Category Owns Its Colour Rule.** A category's colour appears only on its own glyph. It never fills a card, a chip or an amount.

## Typography

**Display Font:** Space Grotesk (bundled; regular, medium, semibold)
**Body Font:** DM Sans (bundled; regular, medium, semibold)

**Character:** Space Grotesk gives amounts a precise, slightly technical voice with tabular figures, so columns of rupees line up. DM Sans carries every word around them, soft and plain.

### Hierarchy
- **Display** (Space Grotesk 500, 50/40/32sp, tight negative tracking, tnum): the month's headline totals on Home and group pages.
- **Amount Card** (Space Grotesk 500, 22sp, tnum): the amount on payment and group cards.
- **Headline** (DM Sans 600, 26/22sp): rare screen-level headings.
- **Title** (DM Sans 600, 18/16/15sp): top bar titles (16sp), sheet titles, panel headings.
- **Body** (DM Sans 500 at 15sp for row labels and payees; 400 at 13.5sp and 12sp for supporting text and captions).
- **Label** (DM Sans 600 at 14sp for buttons and tabs; 500 at 12.5-13sp for chips; 600 at 11sp, uppercase, 0.11em tracking for section labels such as "ORGANIZE").

### Named Rules
**The Figures Are Grotesk Rule.** Every amount is set in Space Grotesk with tabular figures (`tnum`). Dates in lists use tabular figures too. Words never use Space Grotesk.

**The Material Roles Rule.** Text maps to the theme's Material type roles or the shared `moneyStyle` and `textStyle` helpers, in sp. Never set ad-hoc sizes per screen.

## Layout

Single-column phone layout. Screen content sits 16dp from the edges; cards and pills use 14dp inner horizontal padding and 12dp vertical. Panel rows are 16dp by 12dp with 12dp between the leading tile, the text and the trailing control. Gaps step through 2, 4, 6, 8, 12 and 24dp; 8dp separates the parts of a card, 12dp separates sibling cards and controls.

The screen is edge to edge. The top bar is 56dp under the status bar inset. The bottom bar is 76dp above the navigation bar inset, with a 1dp Night Raised line on top and a centred pill tray holding the two tabs (Home, Transactions). Lists finish with bottom space so content can scroll clear of a floating button. Touch targets are at least 48dp, icon buttons included.

## Elevation & Depth

Flat by design. Depth is a tonal ladder: Night Field below the page, Night Page, Night Panel, Night Raised, Night Raised 2. Hairline 1dp outlines (Border, Outline) define card and pill edges. Material's surface tint is turned off (transparent), so surfaces never pick up a lavender cast. Modal bottom sheets use Night Panel over a black scrim. No component casts a shadow.

### Named Rules
**The No Shadow Rule.** Separate layers with a tonal step or a 1dp line. If something needs to look "above", raise it one step on the ladder; do not add a shadow.

## Shapes

Two silhouettes. Everything pressable that holds a label is a full pill: buttons, filter chips, month chips, category pills, navigation tabs. Content containers are rounded rectangles: 20dp for panels, 16dp for payment and group cards, 14dp for the segmented tray and snackbar, 12dp for icon tiles, 10dp for segments. Leading icon tiles are outlined rounded squares, never filled circles. Bank marks are the one small filled circle.

A dashed outline (1.5dp, 3:2 dash) means "add something" or "a note attached to this": the dashed add button, and the description tab that tucks 10dp under a payment card, rounded only at its bottom corners.

## Components

### Buttons
- **Shape:** full pill (height / 2). 32dp by default, 48dp for a primary action at the bottom of a sheet. A 32dp pill (buttons, month chips) still reserves a 48dp touch area around it (`minimumInteractiveComponentSize`), as Material's buttons do.
- **Accent:** Moonlight Lavender fill, On-Lavender text, DM Sans 600. One per screen or sheet.
- **Raised:** Night Raised 2 fill, Text Primary. Secondary actions.
- **Outlined:** 1dp Outline Strong edge, Text Secondary. Tertiary actions.
- **Dashed add:** dashed Line Dashed edge, Moonlight Lavender text. Creating something new.
- **States:** ripple on press; disabled is 40% opacity.
- **Icon action:** a 48dp round, borderless touch target with a 22dp line icon in Text Tertiary.

### Chips
- **Filter chip:** 34dp pill. Off: transparent with a 1dp Outline Strong edge and Text Secondary label. On: Moonlight Lavender fill and On-Lavender label. Fill, edge and label glide between states.
- **Month chip:** 32dp pill. Off: Night Raised fill, Text Tertiary. On: Text Primary fill with Night Page ink. White, not lavender, so the month reads as context rather than a filter.
- **Category pill:** 28dp outlined pill with the category's line icon in its own colour and a Text Secondary label. On a payment card it is its own tap target that opens the category picker.

### Cards / Containers
- **Panel:** Night Panel, 20dp corners, no border by default, rows separated by inset Line Divider hairlines.
- **Payment card:** Night Panel, 16dp corners, 1dp Line Border. Top row: bank mark, payee in Text Tertiary (lighter than the amount on purpose), date in Text Quaternary. Below: the amount in Amount Card type, an optional note, and the category pill at the bottom right. Selected: Lavender Wash fill with a 1.5dp lavender edge. Not counted: greys out to Text Quaternary with a crossed-circle mark; left out of totals adds a strikethrough; faded drops to 75% opacity.
- **Group card:** the payment card's layout with a name, a date range and an outlined icon pill.

### Inputs / Fields
- **Text field:** Night Field background, rounded, with a character-limit variant.
- **Switch:** Material switch themed lavender: Moonlight Lavender track and On-Lavender thumb when on; transparent track, Line Dim edge and Text Quaternary thumb when off.
- **Segmented control:** a Night Panel tray (14dp, 4dp padding) with equal segments; the selected one rises to Night Raised 2 with Text Primary.

### Navigation
- **Bottom bar:** a centred pill tray (Night Raised, 28dp corners, 1dp Night Raised 2 edge) with two tabs. The active tab is a 44dp lavender pill with icon and label; the inactive one is transparent with Text Tertiary.
- **Top bar:** 56dp on Night Page, back arrow on the left, a 16sp semibold title, actions on the right.
- **Underline tabs:** text tabs over a 1dp border line; the active label is Text Primary with a 2dp lavender underline that follows the pager while swiping.
- **Motion:** tab switches crossfade (180ms in, 120ms out). Pushing a page slides it in an eighth of the width with a fade (260ms); popping reverses. The system Back gesture previews the previous screen.

### Snackbar
Light Snack fill on the dark page, On-Snack text and an indigo action, 14dp corners, inset 12dp. Used for undo and transient confirmations.

### Haptics
A few precise ticks at the moments that matter, never a buzz on every tap. All haptics go through Compose's `LocalHapticFeedback`, except the tap tick, which goes through the view because Compose offers nothing that light. Either way they need no permission, follow the phone's Touch feedback setting, and fall back or stay silent on devices that cannot play them.
- **Long-press** a payment card: LongPress (built into `combinedClickable`).
- **Switch** flips: ToggleOn or ToggleOff, from `LekhyaSwitch`.
- **A change is made**: Confirm, played by `LekhyaSnackbarHost` as the Undo snackbar appears.
- **A change is refused** (blocked group add, refused refund link, name taken): Reject, from a `Notice` with that haptic.
- **A button press** (`PillButton`) or **a new pick** of a filter chip, month chip, segment or tab (the bottom tabs, underline tabs): the tap tick from `rememberTapTick`, Android's faintest texture tick (`CLOCK_TICK`). Felt, not heard. Tapping what is already picked plays none.
- **Changing Transactions list** (All, Groups, Refund groups): one tap tick as the pager lands on the new list, whether by swipe or tab. A tab tap ticks at once, so its landing plays none.
- **Tapping a payment card** (or its category pill): the same tap tick.
- **Opening** any other row or card, a week, category or page, icon buttons, scrolling and links: none.

**The Felt Once Rule.** One user action plays one haptic. When a switch has ticked for a change, its snackbar plays none (`Notice(haptic = null)`). A Confirm that comes within 1.5 seconds of a tap tick is already felt, so `LekhyaSnackbarHost` skips it. A Reject always plays: a refusal is new information.

## Do's and Don'ts

### Do:
- **Do** take every colour from the `Lekhya` palette in `Theme.kt` or the Material colour roles it fills.
- **Do** set amounts with `moneyStyle` (Space Grotesk, tabular figures) and words with `textStyle` (DM Sans), in sp.
- **Do** keep one Moonlight Lavender action per screen or sheet.
- **Do** show credits in Money-In Green and keep debits neutral.
- **Do** separate layers with a tonal step or a 1dp outline.
- **Do** use pills for things you press and 16-20dp rounded cards for things you read.
- **Do** keep excluded payments in the list, greyed, with the crossed-circle mark.
- **Do** confirm a change through `LekhyaSnackbarHost` and refuse one with a Reject `Notice`, so its haptic comes with it.

### Don't:
- **Don't** look like a cluttered bank app: no banners, promos, dense cards, or red and green everywhere.
- **Don't** look like gamified fintech: no streaks, confetti, badges, bright gradients or mascots.
- **Don't** ship untinted stock Material 3: no baseline purple, no default surface tint, no unthemed components.
- **Don't** add shadows or elevation tint.
- **Don't** colour spending red or use the accent on amounts.
- **Don't** add a light theme.
- **Don't** hard-code one-off hex colours in screens.
- **Don't** add haptics to taps that only open something, or play two haptics for one action (a Reject after a tap tick is the one exception).
