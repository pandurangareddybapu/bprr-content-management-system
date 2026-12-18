package com.bprr.ecm.content.domain;

import java.util.Locale;

public enum ContentCategory {
  DOCUMENT, IMAGE, AUDIO, VIDEO, ARCHIVE, OTHER;

  public static ContentCategory fromMime(String mime) {
    if (mime == null) {
      return OTHER;
    }
    String m = mime.toLowerCase(Locale.ROOT);
    if (m.startsWith("image/")) {
      return IMAGE;
    }
    if (m.startsWith("video/")) {
      return VIDEO;
    }
    if (m.startsWith("audio/")) {
      return AUDIO;
    }
    if (m.contains("zip") || m.contains("tar") || m.contains("gzip") || m.contains("x-7z") || m.contains("rar")) {
      return ARCHIVE;
    }
    if (m.startsWith("text/") || m.contains("pdf") || m.contains("word") || m.contains("officedocument")
        || m.contains("excel") || m.contains("powerpoint") || m.contains("opendocument") || m.contains("rtf")
        || m.contains("json") || m.contains("xml") || m.contains("csv") || m.contains("markdown")) {
      return DOCUMENT;
    }
    return OTHER;
  }
}
