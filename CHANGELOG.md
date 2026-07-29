## 1.0.3

**Fixes**

* Reading a file to the end no longer reports `MissingPluginException(No implementation found
  for method cancel on channel ...fileStreamEvents.N)`. Flutter closes an event stream by sending
  a final `cancel` after `endOfStream`, and the channel was being torn down before that call
  could be answered. The session is now released when the subscription is cancelled, which
  covers both a completed read and an early cancellation. Affected every finished
  `readFileStream` on both platforms.

## 1.0.2

**Breaking changes**

* `getLostFiles` now returns `List<PluxFile>` instead of `List<File>`, so a recovered result
  keeps its uri, name and size and can be read with `readFileStream`.
* `readFileStream` takes an optional `bufferSize` (256 KB by default).
* `pickFile` now throws `PluxMediaPickerException` on failure instead of returning `null`.
* `quality` applies to images only: video is never re-encoded.
* Removed the unused `ImageSource` enum.

**Fewer copies**

* A file is copied only when it has to be re-encoded. Videos, documents and images picked at
  full quality are now returned as the original uri instead of being duplicated into the cache.
* iOS opens documents in place (`asCopy: false`) rather than copying every pick into the app.
* A camera capture is compressed in place, so it no longer leaves a second file behind.

**Streaming**

* `PluxFile.uri` is now always set, so every picked file can be read with `readFileStream`,
  including gallery and camera results on iOS and recovered lost files.
* Android reads on a background thread: the UI no longer freezes for the duration of the
  transfer, and cancelling a subscription actually stops the native reader.
* Chunks in flight are bounded, so a fast disk cannot queue the whole file in memory.
* Event channels are torn down when a stream ends, is cancelled or the engine detaches.

**Fixes**

* Files with the same name no longer overwrite each other in the cache.
* Compressed images are always written with a `.jpg` name instead of keeping the source
  extension.
* Calling a picker while another call is pending fails the new call instead of leaving the
  previous `Future` unresolved forever.
* Cancelling the camera or the file picker reports a cancellation instead of a save failure.
* `clearCache` removes only the plugin's own files instead of the whole app cache.
* The gallery no longer asks for a storage permission: the Android photo picker does not need
  one. `pickGallery(maxLimit: 1)` no longer hits the multi-select contract limit.
* Fixed a data race while preparing several picked items on iOS, and the reported order now
  matches the order of selection.
* Large images fall back to a downsampled decode instead of running out of memory.
* iOS keeps the security scope open while measuring a file, and reports the actual failure code
  from the camera instead of a generic one.
* Android takes a persistable grant for picked documents, so the uri survives a process restart.

## 1.0.1

* Fixing Android bugs

## 1.0.0

* A Flutter plugin that provides a unified API to pick photos, videos, and files from the device's gallery, camera, and file system.