# Accounts and administration

Open **You → Settings**. Sign in with a password to manage credentials.
A scoped app token has only the access granted to that app and its owner.
Even an administrator’s app token cannot manage the server.

## Password and devices

**Signed-in devices** lets you end another session. To end the current
one, choose **Sign out**. Members can choose **Change password** and
enter the current password and a new one of 12–128 characters. This
signs out every device and revokes every app token. Sign in again with
the new password. The permanent administrator’s credentials are locked.

## App tokens

Choose **App tokens → Create token**. Name the app, select the access
it needs and optionally set an expiration in days. Library access is
required. Choose **Copy** to save the new token privately before
closing the dialog or rotating the screen. If you lose the token, tap
its name, revoke it and create a replacement.

## Server administration

Sign in as the administrator with a password. Changes affect the server
and everyone using it. If your access changes while you edit a form,
the app refreshes your permissions and closes the form.

- **Categories** sets the permissions shared by a group. To delete an
  unused category, first change the signup default and reassign its members.
- **Users** lets you add a member or tap a name to change their category.
  **Inherit** follows the category. **Allow** and **Deny** override it.
  User 1 is locked.
- **Signups** controls the signup mode and default category for new members.
  Choose **Invite only** to create a seven-day, single-use code under
  **Invitations**. Copy it before closing the dialog. Choose **Closed
  signups** to approve applications under **Signup requests**. **Closed**
  restricts account creation to the administrator.
- **Duplicate reports** shows both pages. Dismiss to keep them separate.
  To merge, choose the page to retain and, for channels, separate tabs
  or combined uploads. Check the ID before confirming. Old links open
  the retained page. Merges cannot be undone.

## Server downloads

**Download queue** shows up to 100 visible jobs, with active jobs first.
Administrators can tap **Queue rate limits** to edit delays in seconds
and transfer speed in KiB/s. **Download limits** sets rolling user and
shared category quotas. Blank means unlimited. Zero blocks new requests.

**Metadata reader** selects the preferred provider. Open a profile under
**Downloader profiles** to see its effective options. Reset an override
and save to use the inherited value or default.

Under **Storage**, add an existing writable server directory with its
absolute path. Routing rules apply to future downloads. Use **Unlabeled
downloads** to select files in the default library.

To move files, choose **Set storage** from a video, channel or playlist
menu, or select multiple videos. Confirm the distinct video count and
destination. Whole channels and playlists include items outside the
visible page. Keep both drives mounted. You can hide the progress dialog
and check **Download queue** later. If a move partially fails, check the
reported IDs, resolve the conflicts and review the selection before retrying.
