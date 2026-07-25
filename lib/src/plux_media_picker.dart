import 'dart:io';

import 'package:plux_media_picker/src/plux_media_picker_exception.dart';
import 'package:plux_media_picker/src/messages.g.dart';

enum ImageSource { camera, gallery }

class PluxMediaPicker {
  final PluxMediaPickerApi _api = PluxMediaPickerApi();

  /// Getting photos/videos from camera
  /// In case of an error, it throws [PluxMediaPickerException]

  Future<File?> pickCamera({CameraMediaType mediaType = CameraMediaType.image, double quality = 0.8}) async {
    final result = await _api.pickCamera(mediaType: mediaType, quality: quality);
    return _handleResult(result).firstOrNull;
  }

  /// Getting photos/videos from gallery
  /// In case of an error, it throws [PluxMediaPickerException]
  Future<List<File>> pickGallery({int maxLimit = 10, double quality = 0.8}) async {
    final result = await _api.pickGallery(maxLimit: maxLimit, quality: quality);
    return _handleResult(result);
  }

  /// [multipleSelection] - не учитывается для Android
  Future<List<File>> pickFiles({bool multipleSelection = false, List<String> allowedExtensions = const []}) async {
    final result = await _api.pickFile(multipleSelection: multipleSelection, allowedExtensions: allowedExtensions);
    return _handleResult(result);
  }

  Future<List<File>> getLostFiles() async {
    final result = await _api.getLostFiles();
    return _handleResult(result);
  }

  Future<bool> clearCache() => _api.clearCache();

  List<File> _handleResult(PluxMediaPickerResult result) {
    PluxMediaPickerExceptionCode code;
    switch (result.code) {
      case PluxMediaPickerResultCode.success:
        return result.paths.map((path) => File(path)).toList();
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
