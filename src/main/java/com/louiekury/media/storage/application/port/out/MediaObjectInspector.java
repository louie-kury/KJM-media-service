package com.louiekury.media.storage.application.port.out;

import com.louiekury.media.storage.application.model.ObservedObject;
import java.util.Optional;

public interface MediaObjectInspector {
    Optional<ObservedObject> inspect(String key);
}
