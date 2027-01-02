# Tiles Bot

Android app that runs a Tiles Survive! routine by itself: VIP chests, free recruitment, free shop rewards, mail,
one daily rally, exploration chest, arena, Honor Expedition, Intel Post, alliance crates and donations, gathering,
daily and growth tasks. Each can be switched off. It reads the screen on the phone (ML Kit text recognition, offline).

## Install

1. Open **Releases** and install the newest APK (Android 11 or newer).
2. Open Tiles Bot, tap **Turn on screen control** and switch on "Tiles Bot control".
   If Android says "restricted setting": App info > three dots > Allow restricted settings.
3. Pick the tasks and tap **Start**. Stop from the app or the notification.

## Intel and the alliance duel

With "Only on alliance duel days that count Intel missions" (Settings) the bot first opens the duel page and looks for
"Complete 1 Intel Mission" in today's task list. If it is not there, Intel is skipped and the stamina is kept.

## Interface

Plain Android views. `Ui.kt` holds the building blocks (spacing, cards, buttons, switches, motion), colours are in
`values/colors.xml` and `values-night/colors.xml`, and `TileBoard.kt` draws the run as map tiles. `ScreensTest` opens
every page in light, dark and large text and fails when something is smaller than 48dp to tap.

## Updates and problems

- **Check for updates** gets the newest version from the account server. GitHub sends each build there.
- **Share problem report** makes a zip of the log and a picture of every tap in the last run.

## Task pages

Tap a task for its own page: what it does, its options, and **Run only this now**. Research, Troop training and
Building use resources and start switched off. For Research you choose sections in order of priority. For Building you
choose buildings (the Power Plant at first); the bot reads their requirements in the game and upgrades those first.

## Accounts and server

The app needs an account on https://t-bot.shop (`server/`). People sign up in the app and an admin approves them at
`/admin`. Settings and finished runs are kept per account; game pictures never leave the phone.

Install on the server: point the domain's A record at it, unpack `server/` and run `sudo ./install.sh`. Then save the
`UPLOAD_KEY` from `server/.env` as the GitHub Actions secret `SERVER_UPLOAD_KEY`.

## Spending rules

- Action buttons are pressed only when they are green and show no price. Gem buttons are yellow, so they are never pressed.
- Nothing is touched while another app, such as the Play Store payment sheet, is in front.
- Donations do use normal resources (metal, food and so on).

## Limits

- Any upright (portrait) phone or tablet screen. Buttons are found by text, colour and icon, not by fixed positions.
  Developed from 720x1280 screenshots; other sizes were tested in simulation.
- The game in English. A game update can move buttons.
- The phone needs no PIN or pattern lock for scheduled runs.
- Automation is likely against the game's rules and can get an account banned.

Game logic is in `core/Bot.kt`, screen reading in `core/Vision.kt`.
