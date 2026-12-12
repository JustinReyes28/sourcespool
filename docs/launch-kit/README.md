# SourceSpool v0.2.1 posting kit

Captions and workflow assets for the npm release. This kit highlights SourceSpool's ability to **download public video and audio from the web (YouTube, Instagram, Facebook, Vimeo, TikTok, etc.)** and organize them into an indexed, searchable terminal reference library.

Verified on 18 October 2026: v0.2.1 is available on npm, hosted verification passed, PR #5 and PR #8 are merged, and the GitHub release is published. The captions announce npm availability, online media download support, and library workflow features; social posting stays with the owner. [Installation evidence](https://github.com/JustinReyes28/sourcespool/blob/main/docs/installation-phase-5.5.md).

[Download the posting-kit ZIP](sourcespool-v0.2.1-posting-kit.zip).

## Captions

- [General](general.txt): versatile copy for blogs, newsletters, Discord or community forums.
- [Reddit title and body](reddit.txt): structured post for r/commandline, r/selfhosted, or r/webdev (paste title and body into separate fields).
- [X](x.txt): concise post under 280 weighted characters.
- [LinkedIn](linkedin.txt): professional workflow overview for creators, editors, and researchers.

The captions cover `npx sourcespool@latest`, permanent npm installation, online video/audio downloading via yt-dlp/FFmpeg, and offline library search. Requirements are Windows 11 x64, local NTFS storage and Node 22 or newer (Node 24 LTS recommended). First launch checks existing tools and offers setup if needed. [Installation guide](../installation.md).

## Attachments and alt text

For one image, use note search. For a short sequence, attach context, saved, search and duplicate in that order. All seven PNGs are 1280 × 720; the light image is an alternative to the dark saved image.

1. [01-context.png](../demo/01-context.png): SourceSpool's organize screen shows the Field notes collection, tags light and reference, the note "Look at the reflections," and a destination filename preview.
2. [02-review.png](../demo/02-review.png): The review screen shows a local sample URL, MP4 format, tags, note and destination path before saving.
3. [03-saved.png](../demo/03-saved.png): SourceSpool confirms the sample was saved, showing its relative path, 77,086 verified bytes and a SHA-256 hash prefix.
4. [04-search.png](../demo/04-search.png): Searching for "reflections" returns prism-study with tags light and reference because the word appears in its saved note.
5. [05-duplicate.png](../demo/05-duplicate.png): SourceSpool offers K to keep an existing source/format reference or N to save another with a unique filename.
6. [06-export.png](../demo/06-export.png): SourceSpool confirms a catalogue metadata export and explains that media files need a separate backup.

[03-saved-light.png](../demo/03-saved-light.png): A light rendering of the same saved confirmation, relative path, verified byte count and hash prefix.

The [30-second video](../demo/sourcespool-demo.mp4) is also included in the ZIP.

These are annotated renders of captured production Ink text using an original local sample, recorded on v0.2.0 (18 October 2026) and reused for v0.2.1 (which only relaxed the Node startup version guard). Five-second video holds are editorial timing. The assets demonstrate the library workflow; first-run installation and external-site compatibility require separate evidence. [Capture details](../demo/README.md).

## Links and credit

[Repository](https://github.com/JustinReyes28/sourcespool) · [npm package](https://www.npmjs.com/package/sourcespool) · [Releases](https://github.com/JustinReyes28/sourcespool/releases).

SourceSpool is MIT licensed. External tools and dependencies retain their own licenses. [Yoinks](https://github.com/pablostanley/yoinks) inspired the terminal concept; SourceSpool's application code, workflow, copy, sample media and captures are original.

The [v0.1.0 ZIP](sourcespool-v0.1.0-posting-kit.zip), [v0.2.0 ZIP](sourcespool-v0.2.0-posting-kit.zip) and [earlier preparation drafts](https://github.com/JustinReyes28/sourcespool/blob/main/docs/launch-kit/draft-v0.2.0/README.md) are historical copies. Use the captions and assets linked above for the current kit.
