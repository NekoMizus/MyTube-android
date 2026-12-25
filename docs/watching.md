# Use the app

## Find and watch videos

**Home** ranks videos using your account preferences, watch history,
likes and subscriptions. Tap a topic to narrow the feed. Tap it again to
clear the filter. **On server** shows videos ready to play. Pull down to
refresh. App tokens open the basic catalog.

Choose **You → Settings → Recommendations** to customize Home blocks,
change ranking weights or reduce repeated channels and tags with
**Recommendation diversity**. Choose **Save** to apply the changes across
clients. A shuffle count of 1 keeps score order. **Randomize Home**
ignores scores and diversity. Use **Not interested** in a video menu to
hide a suggestion. **Restore hidden suggestions** removes your personal
exclusions.

Open **Channels → Subscription uploads** for recent videos from creators
you follow. The bell beside a subscription enables upload alerts on the
server. Open the bell on Home or Channels to see recent uploads and mark
alerts read. The app checks for new alerts while visible. Alerts,
recommendation controls and sync require a password session.

**Search** starts in your library. Select **YouTube** or **Nico** for
remote results if your server and account allow it. You can also paste a
video link from your instance, YouTube or Nico. The app looks up the video
ID on your server. A missing video still needs a separate download request.

Tap a video to start playback. Tap the player for playback controls and
fullscreen. Scroll the row below the channel to change quality or
select an audio track. Captions, chapters and downloaded comments appear when available.
Press Back to leave fullscreen. Back on the watch page minimizes the
video so you can keep browsing. Tap the miniplayer to expand it or **×**
to stop. Opening another video or Shorts replaces the current video.

On supported Android 8 and newer devices, tap **Picture in picture** in
the player to float the video over another app. To keep listening when
the phone locks, turn on **You → Settings → Play audio in the background**.
Use the media notification or lock screen to pause and resume. Background
audio starts off. Removing MyTube from Recents stops playback.

## Shorts

Open **Shorts** or tap a Short on Home. Swipe up or down to change
videos, tap to pause or resume, double-tap to like and drag the bottom
bar to seek. Each Short loops until you swipe. **Auto-scroll** advances
when playback finishes. Use the side controls to save, comment or open
the full player. A remote Short needs a server download before playback.

## Download to the server

A cloud icon marks a video that still needs a download. Choose
**Download to server** to queue it. Keep the video open to start playback
when the job finishes, or check **You → Server downloads** later. The
server stores the file. Playback on the phone requires a connection.

## Playlists and personal activity

Use a video’s menu to add it to a playlist or to **Watch later**.
Playlists are shared on the instance. Opening a video in a playlist plays
the next downloaded entry automatically when it immediately follows the current one. Removing an entry from an editable playlist
keeps other copies of the same video.

**You** contains your watch history, liked videos and Watch later list.
Activity is separate for each instance address and account. To display
a list the app requests current details for its IDs from your instance.
Under **Comments** you can write, reply to, edit and delete private
comments. These stay separate from imported discussions.

## Settings and sync

Open **You → Settings** to manage signed-in devices, theme, playback,
privacy and recent searches. With local activity, pausing watch history
also pauses progress. Clearing it removes resume positions. Local history
keeps up to 500 videos. Search history keeps 100 distinct searches.

Sync starts off. To use it, sign in with a password and choose **Turn on
sync** on each device. Select **Copy existing activity from this phone**
first to add missing items. Existing server entries win during import.
Otherwise the phone starts with the account copy alone.

Sync covers watch and search history, pause settings, playback positions,
likes and dislikes, Watch later, subscriptions and private comments.
The server operator can read this data. With sync enabled, pausing or
clearing watch history preserves playback positions. Device preferences
and play counts stay local.

The app saves pending changes on the phone and checks for updates when
you return and every 30 seconds while visible. Choose **Sync now** to
retry. **Disconnect this phone** returns to its original local activity
and discards unsent changes. **Erase synced data** deletes the account
copy and disconnects other devices when they reconnect. Both actions keep
downloads and original local activity.

Signing out keeps this account’s activity and preferences on the phone.
Clearing Android app storage removes all local lists, addresses, pending
edits and saved credentials.

## Connection privacy

The app stores the current token and destination together using a key in
Android Keystore. Passwords are never saved. If secure storage is
unavailable, sign in again after restarting the app. Recent server
addresses and activity are stored in private app preferences.

The API supplies temporary links for media. The player and image loader
use those links without your account token. Some public thumbnails or
avatars may load from other HTTPS hosts.
