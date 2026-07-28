class PluxMediaPickerException implements Exception {
  final String? description;
  final PluxMediaPickerExceptionCode code;

  PluxMediaPickerException({required this.code, required this.description});
}

enum PluxMediaPickerExceptionCode {
  loadFileFailed,
  invalidImageData,
  compressionFailed,
  saveFailed,
  invalidFile,
  permissionAccessDenied,
  mediaTypeGetFailed,
  fileStreamCreationFailed,
}
