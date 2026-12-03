package net.erskrayy.eritemclear.config;

/** A rejected configuration, including the path the administrator must correct. */
public class ConfigurationException extends IllegalArgumentException {
    private final String path;

    public ConfigurationException(String path, String message) {
        super(path + ": " + message);
        this.path = path;
    }

    public ConfigurationException(String path, String message, Throwable cause) {
        super(path + ": " + message, cause);
        this.path = path;
    }

    public String getPath() { return path; }
}
