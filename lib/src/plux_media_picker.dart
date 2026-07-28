import 'dart:core';
import 'dart:typed_data';

import 'package:plux_media_picker/src/plux_media_picker_exception.dart';
import 'package:plux_media_picker/src/messages.g.dart';

class PluxMediaPicker {
  /// Chunk size used by [readFileStream] when the caller does not pick one.
  static const int defaultStreamBufferSize = 256 * 1024;

  /// Shared across instances: the counter names a platform channel, so two pickers must never
  /// hand out the same session.
  static int _sessionId = 0;

  final PluxMediaPickerApi _api = PluxMediaPickerApi();

  /// Getting photos/videos from camera
  /// [mediaType] - image or video
  /// [quality] - compression quality 0.0 - 1.0, applied to images only. Video is never
  /// re-encoded, so the recording is returned as the camera produced it.
  ///
  /// Returns null if the user closed the camera without capturing anything.
  /// In case of an error, it throws [PluxMediaPickerException]
  Future<PluxFile?> pickCamera({CameraMediaType mediaType = CameraMediaType.image, double quality = 0.8}) async {
    final result = await _api.pickCamera(mediaType: mediaType, quality: quality);
    return _handleResult(result).firstOrNull;
  }

  /// Getting photos/videos from gallery
  /// [maxLimit] - max number of files to pick
  /// [quality] - compression quality 0.0 - 1.0, applied to images only.
  ///
  /// An image is only copied when it has to be re-encoded, that is when [quality] is below 1.0.
  /// Videos and full quality images keep their original location.
  ///
  /// Returns an empty list if nothing was selected.
  /// In case of an error, it throws [PluxMediaPickerException]
  Future<List<PluxFile>> pickGallery({int maxLimit = 10, double quality = 0.8}) async {
    final result = await _api.pickGallery(maxLimit: maxLimit, quality: quality);
    return _handleResult(result);
  }

  /// Getting file from file storage
  /// [allowedExtensions] - list of allowed extensions, without a leading dot.
  /// An empty list allows any file type.
  ///
  /// The document is never copied, so the returned [PluxFile] carries only [PluxFile.uri] and
  /// [PluxFile.path] is empty. Use [readFileStream] to read the content.
  ///
  /// Returns null if the user closed the picker without choosing a file.
  /// In case of an error, it throws [PluxMediaPickerException]
  Future<PluxFile?> pickFile({List<String> allowedExtensions = const []}) async {
    final result = await _api.pickFile(allowedExtensions: allowedExtensions);
    return _handleResult(result).firstOrNull;
  }

  /// Reads the file behind [PluxFile.uri] chunk by chunk, so a large file never has to be held
  /// in memory as a whole.
  ///
  /// [bufferSize] - size of a single chunk in bytes. Larger chunks mean fewer platform messages
  /// and more memory per chunk.
  ///
  /// Reading always starts at the beginning of the file. Cancelling the subscription stops the
  /// native reader as well. Every [PluxFile] returned by this plugin can be read this way.
  ///
  /// In case of an error, it throws [PluxMediaPickerException]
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

  /// Getting files that were selected before the system destroyed the Activity.
  /// Used only for Android; on iOS this always returns an empty list.
  ///
  /// The recovered files carry their uri, so they can be read with [readFileStream] just like a
  /// fresh pick. They are reported once and then forgotten.
  Future<List<PluxFile>> getLostFiles() async {
    final result = await _api.getLostFiles();
    return _handleResult(result);
  }

  /// Clears the files the plugin created: compressed images and camera captures.
  ///
  /// On Android it also releases the access granted to documents picked with [pickFile], so
  /// uris returned earlier stop working. Files that were never copied are not affected.
  Future<bool> clearCache() => _api.clearCache();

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