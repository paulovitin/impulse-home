# Camera recordings

The picture is encoded on the car, one minute at a time, into `cam-YYYYMMDD-HHMMSS.mp4` plus a `.tlm` sidecar. Starred clips live in `salvos/` and are kept. Everything else is pruned by age, by size, and when the disk runs low. The encoder writes to the car's memory or, when the driver picks it, to the app folder on a USB stick.

## Cloud copy

A connected Google Drive or Dropbox account receives a **copy of a trip's video**, one MP4 per trip. It is not a third destination: the car's memory and USB stay the only places a new file is written, and the file in the car stays after the copy.

There is one engine, `CloudCopy`, with two ways in. It is in the trip manager (Viagens): ENVIAR on a trip, and Nuvem behind the gear. With `h6_trip_group` set to `0`, the third tile on Destino opens a popup to connect; from there every new trip is sent, because nothing can be chosen trip by trip.

Sign-in, networks, keys and what is sent: step 11 in [trips-and-recordings](trips-and-recordings.md). Video outside any trip is not copied.
