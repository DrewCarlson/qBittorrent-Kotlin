# qBittorrent Kotlin

![Maven Central](https://img.shields.io/maven-central/v/org.drewcarlson/qbittorrent-client?label=maven&color=blue)
![Sonatype Nexus (Snapshots)](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fcentral.sonatype.com%2Frepository%2Fmaven-snapshots%2Forg%2Fdrewcarlson%2Fqbittorrent-client-jvm%2Fmaven-metadata.xml&label=nexus)
![](https://github.com/DrewCarlson/qBittorrent-Kotlin/workflows/Tests/badge.svg)

Multiplatform Kotlin wrapper for the [qBittorrent](https://github.com/qbittorrent/qBittorrent/) Web API using [Ktor](https://ktor.io).

**Features**

- Supports qBittorrent 5.0 to 5.3 (Web API [2.11.2 to 2.16.2](https://github.com/qbittorrent/qBittorrent/blob/master/WebAPI_Changelog.md))
- Two modules: `client` contains all the HTTP code, `models` contains only the serializable data models
- Automatic authentication handling when interacting with the API, or authentication with an API key
- [Coroutine Flow](https://kotlin.github.io/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines.flow/-flow/index.html) APIs wrapping the syncing endpoints
- Add torrents with HTTP/Magnet URLs and file paths

## Usage

For a comprehensive list of available endpoints and to understand the returned data, see the [qBittorrent API Docs](https://github.com/qbittorrent/qBittorrent/wiki/WebUI-API-(qBittorrent-5.0)).

QBittorrentClient only requires `baseUrl` assuming default credentials are used.
```kotlin
val client = QBittorrentClient(
    baseUrl = "http://localhost:8080",
    username = "admin",
    password = "adminadmin",
    // When subscribed to a syncing Flow, the API is polled at this rate
    syncInterval = 5.seconds,
    httpClient = HttpClient(),
    dispatcher = Dispatchers.Default,
)
```

With qBittorrent 5.2 or later, an API key can be used instead of the username and password:
```kotlin
val client = QBittorrentClient.withApiKey(
    baseUrl = "http://localhost:8080",
    apiKey = "qbt_...",
)
```

qBittorrent bans an address after a few failed logins. If it refuses the username and password, the client
doesn't try them again until `login()` is called.

**Add a new torrent:**
```kotlin
val result = client.addTorrent {
    // Add HTTP/Magnet URLs:
    urls.add("magnet:?xt=urn:btih:c12fe1c06bba254a9dc9f519b335aa7c1367a88a")
    // Or torrent file paths:
    torrents.add("~/Downloads/my.torrent")
    // Or torrent file names and ByteArrays:
    rawTorrents["my.torrent"] = getFileBytes()
    // ... configure other optional parameters
    savepath = "/downloads"
    stopped = true
    ratioLimit = 2f
    seedingTimeLimit = 48.hours // or ShareLimits.NO_TIME_LIMIT
    shareLimitAction = ShareLimitAction.STOP
}
when (result.status) {
    AddTorrentResult.Status.ADDED -> println("Added ${result.addedIds}") // IDs require qBittorrent 5.2
    AddTorrentResult.Status.PENDING -> println("qBittorrent is downloading the .torrent file")
    AddTorrentResult.Status.REFUSED -> println("The torrent exists already or is invalid")
}
```

**Subscribe to MainData updates:**
```kotlin
client.observeMainData()
    .collect { mainData ->
        println("Server Status: ${mainData.serverState.connectionStatus}")
        println("Tracking ${mainData.torrents.size} torrents.")
    }
```

**Subscribe to Torrent updates:**

```kotlin
client.observeTorrent("c12fe1c06bba254a9dc9f519b335aa7c1367a88a")
    .collect { torrent ->
        println("${torrent.name} : ${torrent.state}")
    }
```

Note that the `maindata` endpoint is only polled at the provided `syncInterval` while collecting either the
`observeMainData()` or `observeTorrent(...)` `Flow`s.
When all instances of these `Flow`s are completed/cancelled no API endpoints will be called until explicitly requested.

**Update qBittorrent preferences:**

```kotlin
client.setPreferences {
    QBittorrentPrefs::bannedIps set listOf("1.1.1.1", "8.8.8.8")
    QBittorrentPrefs::maxRatioAction set MaxRatioAction.PAUSE_TORRENT
    QBittorrentPrefs::torrentContentLayout set ContentLayout.SUBFOLDER
    // etc..
}
```

## Download

![Maven Central](https://img.shields.io/maven-central/v/org.drewcarlson/qbittorrent-client?label=maven&color=blue)
![Sonatype Nexus (Snapshots)](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fcentral.sonatype.com%2Frepository%2Fmaven-snapshots%2Forg%2Fdrewcarlson%2Fqbittorrent-client-jvm%2Fmaven-metadata.xml&label=nexus)

![](https://img.shields.io/static/v1?label=&message=Platforms&color=grey)
![](https://img.shields.io/static/v1?label=&message=Js&color=blue)
![](https://img.shields.io/static/v1?label=&message=Jvm&color=blue)
![](https://img.shields.io/static/v1?label=&message=Linux&color=blue)
![](https://img.shields.io/static/v1?label=&message=macOS&color=blue)
![](https://img.shields.io/static/v1?label=&message=Windows&color=blue)
![](https://img.shields.io/static/v1?label=&message=iOS&color=blue)
![](https://img.shields.io/static/v1?label=&message=tvOS&color=blue)
![](https://img.shields.io/static/v1?label=&message=watchOS&color=blue)

```kotlin
repositories {
  mavenCentral()
  // (Optional) For Snapshots:
  maven(url = "https://s01.oss.sonatype.org/content/repositories/snapshots/")
}

dependencies {
  implementation("org.drewcarlson:qbittorrent-client:$qbittorrent_version")
  
  // Optional: Just the data models without the client/http lib.
  implementation("org.drewcarlson:qbittorrent-models:$qbittorrent_version")
}
```


Note: it is required to specify a Ktor client engine implementation.
([Documentation](https://ktor.io/clients/http-client/multiplatform.html))

```kotlin
dependencies {
  // Jvm/Android
  implementation("io.ktor:ktor-client-okhttp:$ktor_version")
  implementation("io.ktor:ktor-client-android:$ktor_version")
  // iOS
  implementation("io.ktor:ktor-client-darwin:$ktor_version")
  // macOS/Windows/Linux
  implementation("io.ktor:ktor-client-curl:$ktor_version")
  // Javascript/NodeJS
  implementation("io.ktor:ktor-client-js:$ktor_version")
}
``` 

## Tests

`./gradlew jvmTest` runs the tests that don't need a server.
The tests in `QBittorrentClientTests` run against qBittorrent at `http://localhost:9090` with the username `admin` and
the password `adminadmin`, and need [this file](https://github.com/webtorrent/webtorrent.io/raw/ae9660a25fd387a4b78d65e4205f111cab6e3da9/static/torrents/big-buck-bunny.torrent)
as `~/bbb.torrent`. They remove that torrent again. Enable them with `./gradlew jvmTest -PserverTests=true`.

## License
```
Copyright (c) 2020 Andrew Carlson

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
