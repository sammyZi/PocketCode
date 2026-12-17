# PocketCode

Run the coding agents on your computer from your Android phone.

PocketCode has two parts:

- an Android app;
- a small **bridge** that runs on your computer, next to the agents.

The phone pairs with the bridge once. After that you can do most of what you'd do at the keyboard:

- start sessions and read them live;
- approve or refuse commands;
- review and commit changes;
- open a terminal;
- preview the dev server you're working on.

This works on your Wi-Fi, and also away from it if you turn that on.

```
 Android app  ──TLS (pinned key)──▶  bridge on your computer  ──▶  OpenCode · Claude Code · Grok Build
   (phone)       Wi-Fi, or a                                      (and Cursor's chats, read-only)
                 Cloudflare tunnel
```

## Supported agents

| Agent | What the phone can do |
|---|---|
| **OpenCode** | Everything OpenCode's own terminal app can do. The bridge uses an OpenCode server that's already running, or starts one. |
| **Claude Code** | Start, open and continue sessions, including ones started in Claude Desktop or the `claude` CLI. You also get approvals, plan mode and to-dos, model and effort settings, forking, retry and background tasks. The bridge talks to Claude Code through the [Agent Client Protocol](https://agentclientprotocol.com) adapter. |
| **Grok Build** | Sessions over `grok agent stdio`. The bridge turns it on by itself when `grok` is installed and signed in. |
| **Cursor** | Its agent chats are listed and shown, read-only. Cursor's agent can only be continued inside Cursor. |

## Features

**Chat**
- Replies stream in, with Markdown and code blocks.
- Every tool call shows as a card with its status.
- Stop a turn, or steer it with a message while it runs.
- Attach images, or type by voice.
- Sessions are grouped by project, with a colour per project and a live "working" state.

**Safety**
- Every request has a risk tier. Reading takes one tap, writing asks you to confirm, and anything destructive needs a hold and your fingerprint.
- Approvals are turned off, with the reason shown, while the connection is stale.
- You can add allow rules for each project. Every approval is recorded in an audit log on the computer.

**Changes**
- A diff viewer that highlights changes word by word.
- See whether each change is committed and pushed. Commit, with a suggested message, and push from the phone.
- Browse and search the project's files.

**On the computer**
- A full terminal.
- The terminals already open on the computer, Windows only.
- A browser for your dev servers: `localhost` on the phone means the computer.

**Sharing**
- Share a live session with someone through a link or QR code, protected by a PIN.
- They see it in the PocketCode app and can be given control.

**Away from Wi-Fi**
- Turn on "Reach this computer over the internet" on the bridge. It opens a Cloudflare quick tunnel, and the pairing code includes the public address.
- The phone switches to the public address within about 1.5 seconds when your computer's Wi-Fi address doesn't answer, and switches straight away when the phone changes network.

**Notifications**
- The phone notifies you when a turn finishes, needs you, or fails.

**Desktop window**
- Pair a phone, see every session grouped by project, share a session, and turn on internet access.
- Lives in the tray. Can start when you log in.

## Requirements

- **Phone:** Android 8.0 (API 26) or newer.
- **Computer:** Windows, macOS or Linux. The bridge bundles its own Java.
- **At least one agent installed:**
  - [OpenCode](https://opencode.ai);
  - [Claude Code](https://claude.com/claude-code), which needs Node.js because the bridge runs its adapter with `npx`;
  - Grok Build's `grok` CLI.
- **To build from source:** JDK 17+, and the Android SDK for the app.

## Install

### Bridge (your computer)

Pushing a `v*` tag makes CI build the bridge for Windows, macOS and Linux and attach the builds to a [release](https://github.com/sammyZi/PocketCode/releases). Until there is one, build it from this checkout with the install script for your system.

Windows:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\install.ps1
```

macOS and Linux:

```sh
scripts/install.sh                      # build from source and install
scripts/install.sh pocketcode-*.tar.gz  # or install a downloaded release build
```

The install scripts:

- need no admin or root rights;
- put the `pocketcode` command on your PATH;
- update the bridge when you run them again, after you quit PocketCode from the tray.

Your pairing keys in `~/.pocketcode` are never touched. To uninstall, run the script with `-Uninstall` or `--uninstall`.

Start it by opening **PocketCode**, or run `pocketcode` in a terminal. Run `pocketcode --help` for all options, such as:

- `--agent claude,grok,opencode` to choose the agents;
- `--dir` for the default folder for new sessions;
- `--no-gui` to run without a window;
- `--devices` and `--revoke` to manage paired phones.

### App (your phone)

```sh
./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

## Pair your phone

Pair the phone with the bridge in one of two ways:

- **QR code:** scan the code shown in the bridge's window or terminal, using the phone's camera or the app's scanner.
- **Six-digit code:** if the phone is on the same Wi-Fi, it finds the bridge by itself. Enter the six-digit code the bridge shows. After five wrong codes, codes are refused for a minute.

Pairing gives the phone its own token, stored encrypted with Android's Keystore. Remove a phone from the desktop window, or with `pocketcode --revoke <name>`.

## Security

- **TLS with a pinned key:** the bridge creates its own TLS key, and the pairing code carries that key's fingerprint. The app trusts only that key. Over the internet, the tunnel's own certificate is used.
- **Every request is authenticated** with the phone's token.
- **Local addresses only:** the bridge listens on your Tailscale or Wi-Fi address, never on all interfaces unless you ask for it. The dev-server browser only reaches the computer's own servers (loopback addresses).
- **Away from Wi-Fi is off by default:** the tunnel only runs while that setting is on.
- **Nothing in your repositories:** allow rules and the audit log stay in `~/.pocketcode`.

## Claude Desktop and Claude Code

Claude Desktop, the `claude` CLI and the phone all read and write the same session transcript on disk:

- **Typing on the computer:** what you type in Claude Desktop or the CLI shows up on the phone as it's written.
- **Sending from the phone:** if Claude Code has that session open on the computer, the bridge stops it there first, so the two copies never run side by side and drift apart. Claude Desktop then reports that its copy crashed; sending a message there continues it from the full history.
- **Sessions started on the phone** appear in Claude Desktop's list after Claude Desktop restarts. Its window doesn't update live from another program.

If you need both screens live in one session, use Anthropic's Remote Control instead.

## Project layout

| Folder | What's in it |
|---|---|
| `app/` | Android app: Kotlin, Jetpack Compose, Material 3 |
| `bridge/` | Ktor server with a Compose Desktop window and tray. It runs the agents and talks to the phone. |
| `protocol/` | Event and command models shared by the app and the bridge, and the risk-tier classifier |
| `scripts/` | Install scripts for the bridge |
| `.github/workflows/` | Builds the bridge for Windows, macOS and Linux on every `v*` tag |

## Development

```sh
./gradlew :bridge:test :protocol:test :app:testDebugUnitTest  # tests
./gradlew :bridge:run                                         # run the bridge from source
./gradlew :bridge:jpackage                                    # self-contained bridge with bundled Java
./gradlew :app:assembleRelease                                # release APK
```

## Licence

[MIT](LICENSE). Bundled fonts and assets keep their own licences, in [`licenses/`](licenses):

- Hanken Grotesk and JetBrains Mono (OFL);
- xterm.js (MIT);
- Open Doodles (CC0).
