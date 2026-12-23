<img src="docs/banner.png" alt="Rootfox TV" width="480">

# Rootfox TV

*Tested, not trusted.* A hardened build of [CloudStream](https://github.com/recloudstream/cloudstream) for Android phones, tablets and Android TV.

**[Download the latest APK](https://github.com/rootfoxdev/rootfox-tv/releases/latest)**

The app comes with no plugins, no sources and no content. Plugins are third-party code: read them before you add them, and only use sources you have the rights to watch.

## What is different from CloudStream

**Fox Shield**
- Removed permissions: all-files access, installing apps, silent updates, listing your installed apps. The build fails if a library brings one back.
- Plain HTTP is blocked, apart from the app talking to itself for torrent streaming.
- Downloads check TLS certificates.
- A link or web page can't add a plugin repository without a confirmation that shows the address.
- Plugins don't update themselves unless you turn that on.
- Android backup is off.

**Turbo downloads**
- 8 connections per video by default, up to 16, over HTTP/1.1 so they are real separate connections.
- Connections are reused between parts and HLS segments.
- Dropped connections carry on from the last byte. Error pages and wrong ranges are never written into the file.
- Optional Wi-Fi only mode.
- Optional hand-off to 1DM, with referer, user agent and headers.

## Signing

Releases need two repository secrets: `ROOTFOX_KEYSTORE_BASE64` and `ROOTFOX_KEYSTORE_PASSWORD`. Keep a private backup of the key. Without it you can't update an installed copy of the app.

## Pulling in CloudStream updates

```
git remote add upstream https://github.com/recloudstream/cloudstream.git
git fetch upstream && git merge upstream/master
```

## Licence

GPL-3.0, the same as CloudStream. All credit for the base app goes to its contributors.
