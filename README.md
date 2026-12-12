> **2Agent** — downstream build maintained by Ktwo, based on [Zhou-Shilin/Aether](https://github.com/Zhou-Shilin/Aether) (GPL-3.0).

<p align="center">
  <img src="app/src/main/res/drawable-nodpi/aether_mark.png" width="128" height="128" alt="2Agent · Pi + FreeHand">
</p>

<h1 align="center">2Agent</h1>

[简体中文](README_zh.md) · [2Agent releases](https://github.com/kktwo2923-creator/Pi-Agent/releases) · [Builds](https://github.com/kktwo2923-creator/Pi-Agent/actions/workflows/build-pi-agent-apk.yml) · [Issues](https://github.com/kktwo2923-creator/Pi-Agent/issues)

**One conversation, two engines.** Switch between Pi and FreeHand below the model name. Both use the same conversation, model settings, selected skill instructions and Alpine `/workspace`. Pi’s Termux directory remains separate.

## Get started

1. Use a signed APK from this repository’s Releases, or [build from source](docs/BUILD-2AGENT.md) if none is available. Unsigned CI artifacts are not installable. Android 8.0+, arm64-v8a, `com.baimoqilin.aether`. Install over the original 2Agent with the same signing key to retain its data. The separate `top.ktwo.twoagent` preview is not replaced.
2. Configure a model and initialize Alpine. The bundled FreeHand engine installs Python 3 on first use if missing. Adjust turn, timeout and output limits in Engines & workspace.
3. Ask for a Markdown link such as `[Report](/workspace/report.pdf)`. Tap the folder in the chat header to search by file name, path or link label and open the preview.

## Chat files

On demand, the panel indexes explicit Markdown files and images in completed assistant replies from the current chat. It deduplicates newest first, up to 100 entries and one million characters. This is not a filesystem scan, a backup or per-chat storage. Use absolute paths and percent-encode spaces, `#`, `?` and `%`. Both `twoagent://workspace/` and `minis://workspace/` mean this app’s own `/workspace/`, never Minis data or actions.

## Tools

Pi provides extensions, subagents, MCP, Chrome and Phone Use where installed and authorized. FreeHand retains the saved Pi choices without executing them. It exposes `bash`, `read`, `write`, `edit`, `ls`, `find` and `grep`. Dedicated text tools handle UTF-8 files up to 1 MiB, unique exact edits, filename globs and literal searches. Their options differ from Pi’s. The Alpine shell is not a per-chat sandbox.

See the [extension API](docs/AETHER_EXTENSIONS.md), [build instructions](docs/BUILD-2AGENT.md) and [privacy notes](docs/PRIVACY.md). Include the platform, version, engine and reproduction steps when reporting an issue.

## Credits & license

2Agent by Ktwo · Based on [Aether](https://github.com/Zhou-Shilin/Aether) © Shilin “BaimoQilin” Zhou. Thanks to the Pi, FreeHand, OpenMinis/ish-arm64 and Termux contributors.

[GPL-3.0](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md) · [FreeHand notices](shared/src/commonMain/composeResources/files/freehand/THIRD_PARTY_NOTICES.md)
