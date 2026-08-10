import 'dart:core';
import 'dart:typed_data';

import 'package:plux_media_picker/src/messages.g.dart';
import 'package:plux_media_picker/src/plux_media_picker_exception.dart';

class PluxMediaPicker {
  /// Chunk size used by [readFileStream] when the caller does not pick one.
  static const int defaultStreamBufferSize = 256 * 1024;

  /// Shared across instances: the counter names a platform channel, so two pickers must never
  /// hand out the same session.
  static int _sessionId = 0;

  final PluxMediaPickerApi _api = PluxMediaPickerApi();

  /// Getting a photo or a video from the camera.
  ///
  /// [mediaType] - [PluxMediaType.image] or [PluxMediaType.video].
  /// [quality] - compression quality 0.0 - 1.0, applied to images only. Video is never
  /// re-encoded, so the recording is returned as the camera produced it.
  ///
  /// Returns null if the user closed the camera without capturing anything.
  /// In case of an error, it throws [PluxMediaPickerException]
  Future<PluxFile?> pickCamera({
    PluxMediaType mediaType = PluxMediaType.image,
    double quality = 0.8,
  }) async {
    _rejectFileMediaType(mediaType, 'pickCamera');

    final result = await _api.pickCamera(mediaType: mediaType, quality: quality);
    return _handleResult(result).firstOrNull;
  }

  /// Getting photos and videos from the gallery.
  ///
  /// [maxLimit] - max number of files to pick.
  /// [quality] - compression quality 0.0 - 1.0, applied to images only.
  /// [mediaType] - restricts the picker to images or to videos; null shows both.
  /// [asFile] - guarantees a [PluxFile.path] by copying whatever is not a file yet into the
  /// plugin's cache, so a caller that needs a real file does not have to follow up with
  /// [copyToFile].
  ///
  /// With [asFile] left off an image is only copied when it has to be re-encoded, that is when
  /// [quality] is below 1.0; videos and full quality images keep their original location and are
  /// read with [readFileStream].
  ///
  /// Returns an empty list if nothing was selected.
  /// In case of an error, it throws [PluxMediaPickerException]
  Future<List<PluxFile>> pickGallery({
    int maxLimit = 10,
    double quality = 0.8,
    PluxMediaType? mediaType,
    bool asFile = false,
  }) async {
    if (mediaType != null) _rejectFileMediaType(mediaType, 'pickGallery');

    final result = await _api.pickGallery(
      maxLimit: maxLimit,
      quality: quality,
      mediaType: mediaType,
      asFile: asFile,
    );

    return _handleResult(result);
  }

  /// Getting documents from the file storage.
  ///
  /// [allowedExtensions] - list of allowed extensions, without a leading dot.
  /// An empty list allows any file type.
  /// [maxLimit] - max number of documents to pick; one by default.
  ///
  /// The documents are never copied, so [PluxFile.path] is null. Use [readFileStream] to read the
  /// content, or [copyToFile] when a real file is needed.
  ///
  /// Returns an empty list if nothing was selected.
  /// In case of an error, it throws [PluxMediaPickerException]
  Future<List<PluxFile>> pickFiles({
    List<String> allowedExtensions = const [],
    int maxLimit = 1,
  }) async {
    final result = await _api.pickFiles(allowedExtensions: allowedExtensions, maxLimit: maxLimit);
    return _handleResult(result);
  }

  /// Reads the file behind [uri] chunk by chunk, so a large file never has to be held in memory
  /// as a whole.
  ///
  /// [uri] is [PluxFile.uri] - an opaque handle, not a path.
  /// [bufferSize] - size of a single chunk in bytes. Larger chunks mean fewer platform messages
  /// and more memory per chunk.
  ///
  /// Reading always starts at the beginning of the file. Cancelling the subscription stops the
  /// native reader as well. Every [PluxFile] returned by this plugin can be read this way.
  ///
  /// Throws [PluxMediaPickerException] when the handle is unknown; a failure to read the bytes
  /// is reported on the stream itself.
  Future<Stream<Uint8List>> readFileStream(String uri, {int bufferSize = defaultStreamBufferSize}) async {
    if (uri.isEmpty) {
      throw PluxMediaPickerException(
        code: PluxMediaPickerExceptionCode.fileStreamCreationFailed,
        description: 'PluxFile.uri is empty, there is nothing to read',
      );
    }
    if (bufferSize <= 0) {
      throw ArgumentError.value(bufferSize, 'bufferSize', 'must be greater than zero');
    }

    final instanceName = await _api.readFileStream(uri, (++_sessionId).toString(), bufferSize);
    if (instanceName == null) {
      throw PluxMediaPickerException(
        code: PluxMediaPickerExceptionCode.fileStreamCreationFailed,
        description: 'Cannot create file stream',
      );
    }

    final stream = fileStreamEvents(instanceName: instanceName);
    return stream.map((e) => e.data);
  }

  /// Copies the content of [file] to [destinationPath] and describes the copy.
  ///
  /// The bytes never enter Dart, so this is the cheap way to get a real file: reading a large video
  /// through [readFileStream] only to write it back to disk would push every byte across the
  /// platform channel. Use [readFileStream] when the content is only passed through.
  ///
  /// The copy reports the same [PluxFile.source] as [file].
  ///
  /// In case of an error, it throws [PluxMediaPickerException]
  Future<PluxFile> copyToFile(PluxFile file, String destinationPath) async {
    if (file.uri.isEmpty) {
      throw PluxMediaPickerException(
        code: PluxMediaPickerExceptionCode.invalidFile,
        description: 'PluxFile.uri is empty, there is nothing to copy',
      );
    }

    final result = await _api.copyToFile(file.uri, destinationPath, file.source);
    final copy = _handleResult(result).firstOrNull;

    if (copy == null) {
      throw PluxMediaPickerException(
        code: PluxMediaPickerExceptionCode.saveFailed,
        description: 'The copy of ${file.name} was not reported',
      );
    }

    return copy;
  }

  /// Getting files that were selected before the system destroyed the Activity.
  /// Used only for Android; on iOS this always returns an empty list.
  ///
  /// The recovered files carry their handle, so they can be read just like a fresh pick. They are
  /// reported once and then forgotten.
  Future<List<PluxFile>> getLostFiles() async {
    final result = await _api.getLostFiles();
    return _handleResult(result);
  }

  /// Clears the files the plugin created - compressed images and camera captures - and forgets
  /// every handle it handed out, giving back the document grants taken along the way.
  ///
  /// Files that were never copied are not affected, but their handles stop resolving.
  Future<bool> clearCache() => _api.clearCache();

  void _rejectFileMediaType(PluxMediaType mediaType, String method) {
    if (mediaType != PluxMediaType.file) return;

    throw ArgumentError.value(
      mediaType,
      'mediaType',
      '$method works with images and videos; use pickFiles for documents',
    );
  }

  List<PluxFile> _handleResult(PluxMediaPickerResult result) {
    PluxMediaPickerExceptionCode code;
    switch (result.code) {
      case PluxMediaPickerResultCode.success:
        return result.pluxFiles;
      case PluxMediaPickerResultCode.loadFileFailed:
        code = PluxMediaPickerExceptionCode.loadFileFailed;
      case PluxMediaPickerResultCode.invalidImageData:
        code = PluxMediaPickerExceptionCode.invalidImageData;
      case PluxMediaPickerResultCode.compressionFailed:
        code = PluxMediaPickerExceptionCode.compressionFailed;
      case PluxMediaPickerResultCode.saveFailed:
        code = PluxMediaPickerExceptionCode.saveFailed;
      case PluxMediaPickerResultCode.invalidFile:
        code = PluxMediaPickerExceptionCode.invalidFile;
      case PluxMediaPickerResultCode.permissionAccessDenied:
        code = PluxMediaPickerExceptionCode.permissionAccessDenied;
      case PluxMediaPickerResultCode.mediaTypeGetFailed:
        code = PluxMediaPickerExceptionCode.mediaTypeGetFailed;
    }
    throw PluxMediaPickerException(code: code, description: result.errorMessage);
  }
}
