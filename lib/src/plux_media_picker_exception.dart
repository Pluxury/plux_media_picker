class PluxMediaPickerException implements Exception {
  final String? description;
  final PluxMediaPickerExceptionCode code;

  PluxMediaPickerException({required this.code, required this.description});

  @override
  String toString() => description == null || description!.isEmpty
      ? 'PluxMediaPickerException(${code.name})'
      : 'PluxMediaPickerException(${code.name}): $description';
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
