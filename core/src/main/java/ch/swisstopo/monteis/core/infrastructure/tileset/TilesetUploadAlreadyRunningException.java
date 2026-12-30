package ch.swisstopo.monteis.core.infrastructure.tileset;

public class TilesetUploadAlreadyRunningException extends RuntimeException {

  public static final String MESSAGE_KEY = "tiles.upload.alreadyRunning";

  public TilesetUploadAlreadyRunningException() {
    super("A tileset upload is already running");
  }
}
