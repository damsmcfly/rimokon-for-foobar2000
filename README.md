<img src="docs/logo.svg" alt="" width="96">

# Rimokon for foobar2000

*Rimokon* (リモコン) is Japanese for remote control.

An Android remote for foobar2000.

Needs Android 8.0 or later, and [Rimokon Server](https://github.com/damsmcfly/rimokon-server/tree/library) on the
computer (a plugin for foobar2000).

<p>
  <img src="docs/screenshots/playing.png" alt="Playing" width="31%">
  <img src="docs/screenshots/recently-added.png" alt="Recently added" width="31%">
  <img src="docs/screenshots/bottom-bar.png" alt="Choosing the bottom bar" width="31%">
  <img src="docs/screenshots/settings.png" alt="Settings" width="31%">
  <img src="docs/screenshots/themes.png" alt="Color themes" width="31%">
  <img src="docs/screenshots/playing-light.png" alt="Playing, in light mode" width="31%">
</p>

## Features

**Control**
- Play, pause, skip, seek, volume, shuffle and repeat
- Works from the lock screen, the notification, a home screen widget and the volume keys
- Choose foobar2000's output device
- Sleep timer, which can wait for the end of the track or album
- Several computers, found automatically on your network

**Your music**
- Browse by album, artist, genre, composer, label or folder
- Recently added albums, and search in all tags, also with foobar2000's own queries
- Random album, from everything or only an artist, genre, label or folder
- Large libraries: alphabetical index beside long lists

**Playlists and queue**
- Create, rename, sort and reorder playlists
- Play next, or add to the queue: tracks, albums or whole folders
- Goes back to your playlist when the queue is finished

**Your way**
- Choose what's in the bottom bar
- Light and dark, with Monokai Pro and Gruvbox themes and any accent color
- Lists use the whole screen while you scroll
- Text size, track numbers in playlists, codec and sample rate, and a volume bar you can hide
- Left-handed mode
- No ads, no account, no tracking

## On the computer

1. Install [Rimokon Server](https://github.com/damsmcfly/rimokon-server/tree/library) in foobar2000.
2. Add your music directories in its settings (needed for Folders).
3. If the phone can't connect, allow port 8890 through the computer's firewall.

Rimokon Server 1.1 or later also has a web interface with the same design. Open `http://localhost:8890` on the computer, or use the
computer's address on another device, for example `http://192.168.1.5:8890`.

<p>
  <img src="docs/screenshots/web-playing.png" alt="Playing, in the browser" width="49%">
  <img src="docs/screenshots/web-recently-added.png" alt="Recently added, in the browser" width="49%">
</p>

The app also works with the official Beefweb 0.9 or later, but without the Albums, Artists, Genres, Composers,
Labels, Recently added and Search views, and covers in Folders need some setup. DeaDBeeF has Beefweb as well, but that is untested.

## On your phone

1. Download the APK from the [releases](https://github.com/damsmcfly/rimokon-for-foobar2000/releases) and open it.
2. Open Rimokon and tap *Find on my network*. Phone and computer must be on the same network.

## Staying up to date

Rimokon checks for a new release once a day when you open it, and tells you when one is out. You can turn this off or
check yourself in Settings > Update.

To get updates installed for you, use [Obtainium](https://github.com/ImranR98/Obtainium):

1. Install Obtainium.
2. Tap **Add App** and paste `https://github.com/damsmcfly/rimokon-for-foobar2000`.
3. Tap **Add**.

Obtainium will then install each new release as it comes out.

If you already installed Rimokon from the Releases page, Obtainium updates it in place, and your settings are kept.

Rimokon Server doesn't update itself. New versions are on its
[releases page](https://github.com/damsmcfly/rimokon-server/releases).

## Security

Rimokon Server uses plain HTTP, so its password can be read by others on the same network. Don't expose port 8890
to the internet; use a VPN or an HTTPS reverse proxy (https:// addresses work). Passwords are
stored in the app's private storage and excluded from backups.

## For developers

See [how to build the app, publish releases and find your way in the code](docs/development.md).

## Disclaimer

Rimokon is unofficial, and not affiliated with the authors of foobar2000 or Beefweb.

## License

Copyright © 2026 Damien Gosset ([sweeep.fr](https://www.sweeep.fr/))

Rimokon is free software under the [MIT License](https://github.com/damsmcfly/rimokon-for-foobar2000/blob/main/LICENSE).
You may use, change and share it, as long as you keep the
copyright notice and the license with it.
