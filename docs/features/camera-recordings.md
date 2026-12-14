# Camera recordings

The picture is encoded on the car, one minute at a time, into `cam-YYYYMMDD-HHMMSS.mp4` plus a `.tlm` sidecar. Starred clips live in `salvos/` and are kept. Everything else is pruned by age, by size, and when the disk runs low. The encoder writes to the car's memory or, when the driver picks it, to the app folder on a USB stick.

## Cloud copy

A connected account receives a **copy of clips that have already finished**. It is not a third destination: Memória do carro and USB stay the only places a new file is written. The local file is not deleted when the copy succeeds.

The control is the third tile on Destino, **Conectar nuvem**. The Drive and Dropbox marks sit on its subtitle line, and the tile is the same height as Memória do carro and USB. Tapping it opens one popup. Before an account is connected it offers Google Drive and Dropbox. After that it is the account screen: the service icon, the signed-in account when the provider returns it, the joined network used to send, how many clips are already copied and how many are still waiting, sync (always, any Wi-Fi, or the network the car is on when that option is tapped), and disconnect. Progress, a full account and an expired sign-in stay on that same screen.

| | |
|---|---|
| When it sends | Nothing is recording, and the head unit is on the joined Wi-Fi the driver saved (or allowed once). The car's own hotspot is not an uplink. |
| What it sends | Oldest finished clip first, then its `.tlm`. A `.part` is never sent. A name already confirmed is skipped. |
| Where it lands | A folder named `Impulse` in the driver's Drive (`drive.file`, files this app creates) or Dropbox app folder. |
| Sign-in | Google: a QR of the link that already contains the device code. The phone signs in and allows access; the car is polling, so nothing is typed on the head unit. The code stays on screen in case the link opens blank. Dropbox: a QR of a page on the internet, not on the car's Wi-Fi. The phone uses its own connection, allows Dropbox, and pastes the long code on that page. The car picks the code up on its own connection and exchanges it. Nothing is typed on the head unit. The two devices do not have to be on the same network. The car does need its own internet within a few minutes of the paste. With no relay address, the phone still opens Dropbox on its own internet and the long code is typed on the head unit. |
| Keys | `google.drive.clientId`, `google.drive.clientSecret` (only when that client has one), `dropbox.appKey`, and `dropbox.relayUrl` (the https origin of that page), in `local.properties`. Empty means that provider, or the Dropbox page, is not configured. The values are not in the repository. |
| Tokens | App-private preferences. Disconnect revokes them. The list of names already copied stays, so reconnecting the same account does not send those clips again. |

The worker is `RecordingCloudSync`. Which clip is next is `RecordingCloud`, covered by a JVM test.
