# Use the app

## Find and watch videos

**Home** displays the catalog. Choose **On server** to see videos that
are ready to play, or filter by provider or Shorts. Pull down to refresh.
Open **Channels** to browse creators and subscribe on this device.

**Search** starts in your library. Select **YouTube** or **Nico** for
remote results if your server and account allow it. You can also paste a
video link from your instance, YouTube or Nico. The app looks up the video
ID on your server. A missing video still needs a separate download request.

Tap a video to start playback. Tap the player for playback controls and
fullscreen. Scroll the row below the channel to change quality or
select an audio track. Captions, chapters and downloaded comments appear when available.
Press Back to leave fullscreen. Moving the app to the background pauses
playback.

## Download to the server

A cloud icon marks a video that still needs a download. Choose
**Download to server** to queue it. Keep the video open to start playback
when the job finishes, or check **You → Server downloads** later. The
server stores the file. Playback on the phone requires a connection.

## Playlists and personal activity

Use a video’s menu to add it to a playlist or to **Watch later**.
Playlists are shared on the instance. Opening a video in a playlist plays
the next entry automatically. Removing an entry from an editable playlist
keeps other copies of the same video.

**You** contains your watch history, liked videos and Watch later list.
The app stores these, playback positions and subscriptions separately for
each instance address and account on the device. They remain after sign-out
and do not sync with other clients. To display a list the app requests
current details for its IDs from your instance.

Choose **Pause watch history** to stop recording views and progress.
**Clear watch history** removes all recorded views and resume positions
for this account. History keeps up to 500 videos. Clearing Android app storage removes
all local lists, addresses and saved credentials.

## Connection privacy

The app stores the current token and destination together using a key in
Android Keystore. Passwords are never saved. If secure storage is
unavailable, sign in again after restarting the app. Recent server
addresses and activity are stored in private app preferences.

The API supplies temporary links for media. The player and image loader
use those links without your account token. Some public thumbnails or
avatars may load from other HTTPS hosts.
