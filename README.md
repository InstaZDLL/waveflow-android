# WaveFlow for Android

Native Android client for [WaveFlow](https://github.com/InstaZDLL/WaveFlow) — a
local-first music player. Kotlin + Jetpack Compose + Media3.

> **Status:** local-first. Plays, browses, searches and organises the device's
> own files, and streams from a WaveFlow server — see [Server](#server).

## Stack

- **Language:** Kotlin
- **UI:** Jetpack Compose + Material 3, in the Sonic Editorial design
  language, dark and light; DM Sans and Playfair Display bundled
- **Audio:** [Media3](https://developer.android.com/media/media3) / ExoPlayer via
  a `MediaSessionService` — background playback + lock-screen / notification
  controls out of the box
- **Library source:** `MediaStore` (device audio, read-only for now)
- **Local store:** Room — playlists only; tracks are never duplicated out of
  `MediaStore` (schemas versioned under `app/schemas/`)
- **Images:** Coil
- **Server:** OkHttp + kotlinx.serialization; session tokens in DataStore
- **DI:** manual container for now (`AppContainer`); Hilt later
- **Min SDK:** 26 (Android 8.0) · **Target SDK:** 36 · **Compile SDK:** 37

## Project layout

```
app/src/main/java/app/waveflow/
├─ WaveFlowApp.kt          Application + manual DI container
├─ MainActivity.kt         Scaffold → permission gate → LibraryScreen
├─ model/
│  ├─ Song.kt              Domain model, source-agnostic
│  ├─ Album.kt / Artist.kt Derived from the song list
│  ├─ Library.kt           Loaded library; albums / artists / index derived lazily
│  ├─ Playlist.kt          Local playlist + entries
│  ├─ Grouping.kt          List<Song> → albums / artists
│  └─ Search.kt            Accent-insensitive filtering over a Library
├─ data/
│  ├─ LibraryStore.kt               Application-scoped library, loaded once
│  ├─ MusicRepository.kt            Library abstraction (Flow<List<Song>>)
│  ├─ MediaStoreMusicRepository.kt  MediaStore query + ContentObserver
│  ├─ PlaylistRepository.kt         Local playlist abstraction
│  ├─ RoomPlaylistRepository.kt     Room-backed implementation
│  ├─ local/                        Room entities, DAO, database
│  └─ remote/                       WaveFlow server: HTTP, auth, session, catalogue
├─ playback/
│  ├─ PlaybackService.kt          Media3 MediaSessionService (ExoPlayer)
│  ├─ PlaybackController.kt       Playback facade + PlaybackState
│  ├─ Media3PlaybackController.kt MediaController connection → StateFlow
│  ├─ MediaItemMapper.kt          Song / RemoteSong → MediaItem, and back
│  ├─ PlayingTrack.kt             What the player holds, whatever its source
│  └─ RemoteStreamResolver.kt     Marker URI → ticketed stream URL
└─ ui/
   ├─ theme/                Sonic Editorial tokens (dark and light), type, shapes, motion; OKLCH
   ├─ DurationFormat.kt     m:ss / h:mm:ss
   ├─ Labels.kt             Unknown artist / album fallbacks
   ├─ components/           Artwork, TrackRow, AlbumTile, ArtistPortrait, pills,
   │                        WaveMark, WaveFlowSymbol (the breathing W), WaveFlowSheet
   ├─ navigation/
   │  ├─ WaveFlowNavigation.kt    Routes + top-level destinations
   │  ├─ WaveFlowShell.kt         Dock, rail and playback panel by window size
   │  └─ SonicNavigation.kt       Bottom bar and rail
   ├─ home/
   │  └─ HomeScreen.kt            Greeting, now playing or resume, shelves, suggestion, recents
   ├─ library/
   │  ├─ LibraryViewModel.kt      Thin access point to LibraryStore
   │  └─ LibraryScreen.kt         Category pills: songs, albums, artists, playlists, server
   ├─ browse/
   │  ├─ CollectionScreen.kt      Album / artist page
   │  └─ CollectionHeader.kt      Collapsing header and bar, shared with playlists
   ├─ playlists/
   │  ├─ PlaylistsViewModel.kt    Playlist state + writes
   │  ├─ PlaylistsUiState.kt      Playlists + resolved tracks
   │  ├─ PlaylistsScreen.kt       Playlist list + creation
   │  ├─ PlaylistDetailScreen.kt  Header + tracks + drag-to-reorder
   │  ├─ AddToPlaylistSheet.kt    Long-press a song → add
   │  ├─ PlaylistNameDialog.kt    Create / rename prompt
   │  └─ PlaylistMenu.kt          Rename / delete
   ├─ search/
   │  ├─ SearchViewModel.kt       Query → filtered library
   │  └─ SearchScreen.kt          Search field, songs / albums / artists sections
   ├─ server/
   │  ├─ ServerViewModel.kt       Sign in / out, error mapping
   │  ├─ ServerUiState.kt         Session + progress + last failure
   │  ├─ ServerScreen.kt          Sign-in form and account screens
   │  └─ catalog/                 Server tab (radios, podcasts), remote album / artist pages
   ├─ settings/                   Theme, sound, stream quality, cache, server
   ├─ permission/
   │  └─ AudioPermissionGate.kt   Grant / deny / permanently-denied flow
   └─ player/
      ├─ PlayerViewModel.kt    Owns the MediaController; playback commands
      ├─ PlayerUiState.kt      Player state
      ├─ Atmosphere.kt         The cover's light pool (Palette), shared by every cover page
      ├─ Sillage.kt            Progress: tap / drag / screen-reader seeking
      ├─ MiniPlayer.kt         Compact plate above the navigation bar
      ├─ NowPlayingScreen.kt   Full-screen player
      ├─ QueueScreen.kt        Up next, reorderable
      └─ LyricsPane.kt         Synced lyrics
```

One `LibraryStore` at the application level holds the loaded library; four
ViewModels read from it — `LibraryViewModel` (browsing), `PlayerViewModel`
(playback), `PlaylistsViewModel` (playlists), `SearchViewModel` (search).
Adding a screen means adding a ViewModel, never a second `MediaStore` query.

## Build

Open in **Android Studio** (uses its bundled JBR 21) and run the `app` config,
or from the command line:

```bash
./gradlew :app:assembleDebug      # debug APK
./gradlew :app:installDebug       # install on a connected device/emulator
```

> The build requires JDK 21 (Android Studio's bundled JBR). Newer system JDKs
> (e.g. 25) are not yet supported by the Android Gradle Plugin — build via
> Studio or point `org.gradle.java.home` at a JDK 21.

## Tests

```bash
./gradlew testDebugUnitTest      # everything below, no emulator needed
```

All tests run on the JVM. Robolectric provides a real `android.net.Uri` and an
in-memory SQLite for Room, so the DAO is exercised without a device.

| Suite | Covers |
|---|---|
| `PlaylistDaoTest` | duplicate adds, `updatedAt` bumping, positions, `reorder` normalisation, `createWithSong` atomicity, cascade delete |
| `LibraryStoreTest` | loading, read failures, single subscription, retry |
| `PlayerViewModelTest` | contextual play queue, local vs remote queue, controller release |
| `PlaylistsViewModelTest` | flow failures, write failures, resolution order, atomic creation, reorder rollback and staleness |
| `DragStateTest` | drag arithmetic: target rank, visual offset, bounds, `moved` |
| `PlaylistDetailScreenTest` | reorder accessibility actions, order restored after a failed write |
| `SearchTest` | matching by title / album / artist, accent and case folding, prefix ranking |
| `SearchViewModelTest` | query → results, following the library and its filter, server requests: debounce pinned both ways, blank queries, failures, session changes |
| `GroupingTest` | album / artist derivation, sorting, missing tags |
| `DurationFormatTest` | `m:ss` / `h:mm:ss` formatting |
| `AtmosphereTest` | the cover's light pool: readable second ink over the whole hue wheel, a new cover never starts from the previous one |
| `SillageTest` | the player's progress line: tap, drag-then-release, gestures dropped on a track or duration change, screen-reader and keyboard seeking, remaining time, A-B loop marks |
| `NowPlayingScreenTest` | cover fitting by window and font size, status pills shown only off the defaults, gestures on a repeated track |
| `SillageDureesTest` | what sits between the times keeps its line and its place while the track plays, when a time gains or loses a digit or an hour, with or without a known duration |
| `NowPlayingStatusPillsTest` | each status pill answers on 48 dp, below the progress line's own 48, down to a narrow window at doubled font, next to the times of a track of up to eleven hours, where the row moves below the times; the threshold leaves 48 dp to each pill at any density; the elapsed and remaining times stay in place |
| `QueueScreenTest` | previous / current / up next, row menus by long press and keyboard, keys of repeated tracks |
| `PlaybackRulesTest` | player label, place in the queue, end of queue under shuffle and repeat, French plurals |
| `WaveFlowSymbolTest` | the W's breath: when, how deep, settling on pause |
| `HttpServerApiTest` | request shapes, error classes, URL handling, unknown fields |
| `ServerSessionRepositoryTest` | token refresh and rotation, session lifetime, sign-out |
| `ServerViewModelTest` | validation, error wording, connection progress |
| `ServerScreenTest` | sign-in form, connected account, no token on screen |
| `HttpCatalogApiTest` | search params, flattened details, track ordering |
| `CatalogRepositoryTest` | token plumbing, retry after a refused token |
| `CatalogViewModelTest` | album / artist details and radios: in-flight guard, clear on sign-out, reload on an account switch but not on a token refresh |
| `MediaItemMapperTest` | local vs remote track identity, unreachable marker URI |
| `RemoteStreamResolverTest` | ticket swap, local passthrough, DataSpec preserved |
| `RemoteMediaCacheTest` | second read costs no bytes and no ticket, local bypass |
| `ServerCatalogScreenTest` | radios and podcasts only, retry of a failed read, position and open view kept after process death |
| `VueDuServeurTest` | the open view is saved by name, and state saved by a version that still showed the catalogue can be read back |
| `RemoteCollectionScreensTest` | server album and artist pages: Play and Shuffle, empty album, track tap, waiting for the session, retry |
| `ArtworkUrlsTest` | URL only when a cover exists, proxy prefix, invalid address |
| `ServerImageAuthInterceptorTest` | signing scope, third-party host, refresh on 401 |

Fakes and the `Dispatchers.Main` rule live in `src/test/java/app/waveflow/testing/`.

Compose tests run on the JVM too: `createComposeRule()` works under Robolectric,
so a screen can be composed and driven without a device, pointer gestures
included: `SillageTest` taps and drags the progress line with
`performTouchInput`. Only the playlist reorder keeps its arithmetic apart, in
`DragState`, tested on its own.

## Roadmap

- [x] Local file playback (MediaStore + Media3)
- [x] Full-screen player (seek, shuffle, repeat, artwork-tinted background)
- [x] Album / artist browsing (Navigation Compose + bottom bar)
- [x] Local playlists (Room): create, rename, delete, add / remove tracks
- [x] Drag-to-reorder inside a playlist
- [x] Search across songs, albums and artists (device and server together)
- [x] Compose UI tests (Robolectric, no device)
- [x] Sign in to a WaveFlow server (session, refresh, sign-out)
- [x] Browse the server catalogue (copied on the device, mixed with the local lists)
- [x] Stream from the server (ticketed URLs, seeking)
- [ ] Server user-data sync (playlists, favorites, ratings) — see below
- [x] Playback cache for streamed tracks
- [ ] Android Auto (Media3 `MediaLibraryService`)

## Server

The **Server** tab signs in to a [WaveFlow
Server](https://github.com/InstaZDLL/waveflow-server), keeps the session alive,
and holds the account's radios and podcasts. The server's tracks, albums and
artists live in the library itself, next to the device's own, under a source
filter (*Tout* / *Appareil* / *Serveur*): the client keeps a copy of the
catalogue and follows its changes. A remote album plays like a local one: tap a
track, or use Play / Shuffle. Nothing of the local library is sent anywhere. The
rules are in [`docs/bibliotheque-unifiee.md`](docs/bibliotheque-unifiee.md).

**It needs `waveflow-server` 2.2.2 or later.** Up to 2.2.1, an open range
(`bytes=N-`) stopped 8 MiB after its start (`waveflow-server` #446), and a
seek into an original asks for one: on an older server, playback could stop
about a minute after a seek in a FLAC. This is inferred from the code, not
reproduced, and the client does not check the server's version. What the client
relies on is the server's [API
guide](https://github.com/InstaZDLL/waveflow-server/blob/main/docs/guides/api-v2-guide.md).

Search covers both sources in one list, under the same filter. RFC-003 forbids
guessing that a local track and a server track are the same recording, so
nothing is merged: an album present on both sides shows up twice, and a small
cloud marks the server's. A server library that has not been copied yet is
searched over the network, in its own section, on a tap of *Chercher sur le
serveur* — or as you type under the *Serveur* filter, debounced, each keystroke
dropping the previous request.

Streamed tracks are cached on disk, 200 MB with least-recently-used eviction, in
the app cache directory so the system can reclaim it. The cache **wraps** the
ticket resolver rather than sitting behind it: a cached track asks the server for
nothing at all, and the cache key is the item's — not the stream URL, which
carries a single-use ticket and would never match itself. The key names the whole
rendering — format and bitrate, not just the track — since the server serves the
same track in several versions, exactly as it keys its own cache entries. Device files bypass the cache entirely; they are already on
disk.

The two sources keep distinct types: `RemoteAlbum` / `RemoteArtist` /
`RemoteSong` are not their local counterparts. Their ids are UUIDs rather than
`MediaStore` integers, and nothing can currently say that a remote track is the
same file as a local one.

Playback goes through a **stream ticket**: `POST /tracks/{id}/stream-ticket`
returns a URL that needs no `Authorization` header, which is what lets ExoPlayer
consume it directly — range requests for seeking included. The ticket is minted
when the player opens the track, not when the queue is built: it lives an hour,
and a long queue would outlast it before reaching its last tracks. A
`ResolvingDataSource` does the swap, so local files and remote tracks share one
player and one queue mechanism.

Listing endpoints return a bare array — no total, no cursor — so the end of a
list is inferred from a page shorter than requested.

Cover art comes from `/api/v2/artwork/{artwork_hash}`, behind the same bearer as
the rest of the native API. Coil knows nothing about the session, so an
interceptor signs those requests — and only those: an origin other than the
connected server's (scheme, host and port) is never handed the token.

The URL is keyed on the hash rather than on the entity id, which the endpoint
would also accept. The hash names the content, so the server serves it as
`private, max-age=31536000, immutable` and Coil reads it back from its disk
cache without a single request, for up to a year or until it evicts it;
replacing a cover changes the hash, hence the URL. Keyed on the id, the answer is `private, no-cache`, and every
load outside the memory cache would cost a revalidation round trip. An album
and its tracks also share one hash, hence one cache entry and one download
instead of one per row. No hash means no cover, and no URL — otherwise every
coverless row would cost a 404.

Sign-in posts to `/api/v2/auth/login` with the device model as the session
name, so the server lists it among the account's devices. The access token
lasts fifteen minutes and is renewed through `/api/v2/auth/refresh`; the
refresh token **rotates** on every use, which is why all token work is
serialised behind one mutex — two concurrent renewals would start from the same
token and one would be rejected, dropping a session that was perfectly valid.

Tokens live in a DataStore, protected by the app sandbox rather than by
encryption: `security-crypto` never left alpha and is no longer maintained. A
rooted or unlocked device therefore exposes the refresh token — the mitigation
is that it can be revoked from the server. The file is excluded from cloud
backup and device transfer, so a stored token is not copied onto another
device; signing in there simply asks for the password again.

Cleartext HTTP is permitted, because a self-hosted server usually sits on a LAN
without a certificate. An address typed without a scheme is joined over HTTPS.

Certificate authorities installed by the user are trusted alongside the
system's, in every build. That is what lets a server behind Caddy's
`tls internal` be reached over HTTPS: copy Caddy's root certificate
(`pki/authorities/local/root.crt` in its data directory) to the phone, then
install it from the system settings, under *Security ▸ Encryption & credentials
▸ Install a certificate ▸ CA certificate* (the path varies between vendors).
The trade-off is deliberate: any authority the user installs is trusted too,
including a corporate proxy's or a malicious one, which could then read the
encrypted traffic and the session tokens. For such a server, the only other way
in is cleartext, which exposes the same to anyone on the network.

### Sync

The sync protocol — `/api/v2/sync/snapshot`, `/changes`, `/ack` and a wake-up
socket — already exists server-side, specified in its `RFC-003`. Syncing the
**local** library is nonetheless out of reach, and not because of this app: the
protocol carries server track UUIDs, and RFC-003 states it "never guesses a
local/server track match". Reconciliation is a later milestone with its own
RFC. Until that exists, local playlists stay local.

Whenever it does land, `playlist_songs` will need a Room migration: it keys on
`MediaStore` ids, which do not survive a device re-index, let alone identify a
track to a server.

## License

[GPL-3.0](LICENSE) — same as WaveFlow desktop.

The bundled fonts, DM Sans and Playfair Display, are under the SIL Open Font
License 1.1: see [`licences/polices/`](licences/polices/).
