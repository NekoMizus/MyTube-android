# Connect to an instance

Open **MyTube** and enter the server address under **Instance IP or URL**.
Enter a custom port in **Port** or include it in the URL. Check the address
shown below the fields before tapping **Connect**. The app checks
`/api/v1/info` before asking for credentials.

## Address examples

| Instance IP or URL | Port | Address the app uses |
| --- | --- | --- |
| `192.168.1.20` | Blank | `http://192.168.1.20:5001` |
| `192.168.1.20` | `5000` | `http://192.168.1.20:5000` |
| `tube.example.org` | Blank | `https://tube.example.org` |
| `https://tube.example.org/media` | `8443` | `https://tube.example.org:8443/media` |
| `http://[fd00::5]:8090/api/v1` | Blank | `http://[fd00::5]:8090` |

Private IPs, `localhost` and `.local` names default to HTTP on port 5001.
Port 443 selects HTTPS for a bare address. Other hostnames default to HTTPS.
An explicit `http://` or `https://` uses port 80 or 443 unless you supply
a port. Use a number from 1 to 65535. If both fields specify a port, they
must agree.

Use HTTPS with a certificate your device trusts. HTTP exposes passwords,
tokens and video data to anyone able to inspect the connection. Use it only
for trusted local connections. Enter the final URL directly. The app
does not follow redirects.

## Reach the server from a phone

The [MyTube launcher](https://github.com/NekoMizus/MyTube/blob/main/docs/deployment.md)
starts the API on port 5001 and the optional website on port 5000. Both
accept `/api/v1` requests and listen on the host computer by default.

On a trusted home network, create the first administrator locally, then
restart the server with `./start.sh --lan` or `./start.sh --lan --api-only`.
Connect the phone to the same network and enter the computer’s LAN IP.
Leave **Port** blank for the default API port. See
[LAN access](https://github.com/NekoMizus/MyTube/blob/main/docs/deployment.md#lan-access)
for an example and firewall guidance.

For remote access, use an HTTPS reverse proxy. Forward the API path,
the `Authorization` header and byte range requests for seeking.

On a phone, `localhost` points to the phone. For local development with the
server running on your computer, choose one of these options.

- **Android Studio emulator** — enter `10.0.2.2` and leave **Port** blank.
- **USB debugging** — run `adb reverse tcp:5001 tcp:5001` on the computer,
  then enter `127.0.0.1`. Run `adb reverse --remove tcp:5001` when finished.

If the app cannot connect, open the same address with `/api/v1/info`
appended in the phone’s browser. You should see JSON identifying MyTube
and API version `v1`. Check the network, firewall, port, proxy path and
certificate if you see a timeout, certificate warning or HTML.

## Sign in and switch instances

Create the first administrator locally on the server. Existing users can
sign in with a username and password. **Create account** appears if the
server accepts new users. You may need an invitation or admin approval.

For limited access, [create an app token](administration.md#app-tokens)
from a password session or use **Settings → API access** on the website.
Choose **Use app token** on the phone and paste the `mt_` token.
Your permissions determine which actions appear. Ask the administrator
for **Watch videos** access if you cannot open the library.

Choose **You → Change instance** to sign out and return to setup. The
history icon lists up to five verified addresses. Pick one to fill both
fields or tap its **×** to forget it. Each switch requires a fresh sign-in.

Signing out removes the saved login and asks the server to revoke a password
session. If the server is unreachable, review your sessions on the website.
App tokens stay valid until they expire or you revoke them.
