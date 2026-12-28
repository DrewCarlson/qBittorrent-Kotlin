# Changelog

## 1.1.0

Supports qBittorrent 5.0 to 5.3.

### Added
- `QBittorrentClient.withApiKey(...)` for the API keys of qBittorrent 5.2 and later
- `addTorrent` returns an `AddTorrentResult`: added, pending or refused, with IDs from qBittorrent 5.2 on
- `AddTorrentBody`: `stopped`, `contentLayout`, `stopCondition`, `downloadPath`, `useDownloadPath`,
  `inactiveSeedingTimeLimit`, `shareLimitAction`, `shareLimitsMode`, `addToTopOfQueue` and `forced`
- `ShareLimits` with the values for no limit and the global limit
- `startTorrents` and `stopTorrents`
- `getMainData` for a single request, `observeMainData` can start with older data
- `QBittorrentClient.close()`
- `Torrent`: `infohashV1`, `infohashV2`, `rootPath`, `downloadPath`, `hasMetadata`, `isPrivate`, `comment`,
  `inactiveSeedingTimeLimit`, `maxInactiveSeedingTime`, `shareLimitAction`, `shareLimitsMode` and `error`
- `Category.downloadPath` and more values for `TorrentFilter`, `TrackerStatus` and `MaxRatioAction`
- `QBittorrentPrefs`: `addStoppedEnabled`, `torrentContentLayout`, `torrentStopCondition`,
  `maxInactiveSeedingTimeEnabled`, `maxInactiveSeedingTime` and `shareLimitsMode`

### Changed
- After the server refused the username and password, they aren't tried again until `login()` is called
- `MainData.fullUpdate` is only true for full updates, new tags are added to `MainData.tags` instead of replacing them
- Responses that can't be read throw a `QBittorrentException`
- Cancelling a request no longer throws a `QBittorrentException`
- `QBittorrentPrefs.toString()` has no passwords
- Enums for numbers in the preferences and for trackers have an `UNKNOWN` value

### Fixed
- Login with qBittorrent 5.2 and later
- `addTorrent`: `autoTMM`, several URLs, the unit of `seedingTimeLimit`, `skipChecking` with qBittorrent 5.3
- `setTorrentShareLimits`, `setTorrentDownloadLimit`, `setAutoTorrentManagement`, `renameFile`, `renameFolder`,
  `removeCategories`, `getPieceStates` and `editTrackers`
- Functions that sent GET where qBittorrent 5 only accepts POST, among them `recheckTorrents` and `reannounceTorrents`
- `getPreferences` with qBittorrent 5.3 and with all actions at the share limit
- `getTrackers` with qBittorrent 5.2 and later when a tracker has a problem
- `getTorrents` with unknown states, and tags that started with a space
- `observeMainData` keeps no removed torrents after a full update and reports all errors to its collectors

### Deprecated
- `pauseTorrents` and `resumeTorrents`, `AddTorrentBody.paused` and `rootFolder`, `TorrentFilter.PAUSED` and `RESUMED`,
  `renameFile` and `renameFolder` with an ID, `setTorrentDownloadLimit` without a limit

### Removed
- The targets `macosX64`, `tvosX64` and `watchosArm32`, which Kotlin 2.5 can't compile anymore

### Dependencies
- Kotlin 2.5.0, Ktor 3.6.3, kotlinx.serialization 1.13.0 and kotlinx.coroutines 1.11.0
