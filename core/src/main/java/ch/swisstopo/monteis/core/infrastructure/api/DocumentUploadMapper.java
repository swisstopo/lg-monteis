package ch.swisstopo.monteis.core.infrastructure.api;

import ch.swisstopo.monteis.core.infrastructure.document.DocumentMetadata;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import java.util.Map;
import org.springframework.util.InvalidMimeTypeException;
import org.springframework.util.MimeTypeUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

public interface DocumentUploadMapper {

  /** The multipart limit is higher, for the 3D model. The S3 timeouts are set for this size. */
  DataSize MAX_FILE_SIZE = DataSize.ofMegabytes(50);

  /** Maps an uploaded file to its metadata, cleaned of what browsers add to its name and type. */
  default DocumentMetadata toMetadata(MultipartFile file) {
    if (file.getSize() > MAX_FILE_SIZE.toBytes()) {
      throw new ObjectBusinessValidationException(
          "document.validation.tooLarge", Map.of("max", MAX_FILE_SIZE.toMegabytes() + " MB"));
    }
    return DocumentMetadata.of(
        fileNameOf(file.getOriginalFilename()),
        contentTypeOf(file.getContentType()),
        file.getSize());
  }

  // some browsers send the full client path instead of the file name
  private static String fileNameOf(String originalFileName) {
    String path = originalFileName == null ? "" : originalFileName;
    return path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1).strip();
  }

  private static String contentTypeOf(String contentType) {
    try {
      String normalized = MimeTypeUtils.parseMimeType(contentType).toString();
      return normalized.length() <= DocumentMetadata.MAX_LENGTH
          ? normalized
          : MimeTypeUtils.APPLICATION_OCTET_STREAM_VALUE;
    } catch (InvalidMimeTypeException _) {
      return MimeTypeUtils.APPLICATION_OCTET_STREAM_VALUE;
    }
  }
}
