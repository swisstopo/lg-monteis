package ch.swisstopo.monteis.core.infrastructure.api;

/**
 * API paths shared by the controllers and {@code SecurityConfig}. With a literal on each side a
 * renamed path or path variable would silently drop out of its security rule.
 */
public final class ApiPaths {

  public static final String EXPERIMENT_ID = "id";

  /**
   * The experiment id as a path segment, for mappings in a controller mapped to {@link
   * #EXPERIMENTS}.
   */
  public static final String EXPERIMENT_ID_SEGMENT = "{" + EXPERIMENT_ID + "}";

  public static final String EXPERIMENTS = "/api/experiments";
  public static final String EXPERIMENT = EXPERIMENTS + "/" + EXPERIMENT_ID_SEGMENT;
  public static final String EXPERIMENT_DOCUMENTS = EXPERIMENT + "/documents";
  public static final String EXPERIMENT_DOCUMENT = EXPERIMENT_DOCUMENTS + "/{documentId}";
  public static final String EXPERIMENT_OWNER_CANDIDATES = EXPERIMENT + "/owner-candidates";
  public static final String EXPERIMENT_NOTIFYING_PARAMETERS = EXPERIMENT + "/notifying-parameters";
  public static final String EXPERIMENT_RECIPIENTS = EXPERIMENT + "/recipients";

  public static final String CLOSELY_MONITORED = "/api/closely-monitored";
  public static final String CLOSELY_MONITORED_PARAMETERS = CLOSELY_MONITORED + "/parameters";
  public static final String CLOSELY_MONITORED_RECIPIENTS = CLOSELY_MONITORED + "/recipients";

  public static final String ALL_EXPERIMENT_OWNERS = EXPERIMENTS + "/owners";

  public static final String SENSORS = "/api/sensors";
  public static final String SENSOR_DOCUMENTS = SENSORS + "/{id}/documents";
  public static final String SENSOR_DOCUMENT = SENSOR_DOCUMENTS + "/{documentId}";
  public static final String FULCRUM_REFRESH_SEGMENT = "fulcrum-refresh";
  public static final String SENSORS_FULCRUM_REFRESH = SENSORS + "/" + FULCRUM_REFRESH_SEGMENT;
  public static final String ORGANISATIONS = "/api/organisations";

  public static final String FULCRUM_DOCUMENTS = "/api/fulcrum-documents";
  public static final String FULCRUM_DOCUMENT_CONTENT = FULCRUM_DOCUMENTS + "/{documentId}/content";
  public static final String FULCRUM_SYNC = "/api/fulcrum-sync";
  public static final String FULCRUM_SENSOR = "/api/fulcrum/sensors/{fulcrumId}";

  public static final String TILESETS = "/api/tilesets";
  public static final String CURRENT_TILESET = TILESETS + "/current";
  public static final String TILESET_FILE = TILESETS + "/{tilesetId}/{fileName}";

  private ApiPaths() {}
}
