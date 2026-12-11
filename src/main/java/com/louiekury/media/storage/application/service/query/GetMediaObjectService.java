package com.louiekury.media.storage.application.service.query;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.port.in.query.GetMediaObjectUseCase;
import com.louiekury.media.storage.application.port.out.GetMediaObjectPort;
import java.io.InputStream;
import org.springframework.stereotype.Service;

@Service
public class GetMediaObjectService implements GetMediaObjectUseCase {
    private final GetMediaObjectPort objects;

    public GetMediaObjectService(GetMediaObjectPort objects) {
        this.objects = objects;
    }

    @Override
    public InputStream getMediaObject(String key) {
        try {
            return objects.getMediaObject(key);
        } catch (StorageException error) {
            if (error.getFailure() == StorageFailure.OBJECT_NOT_FOUND) {
                throw new BusinessException(ErrorCode.NOT_FOUND, error);
            }
            throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, error);
        }
    }
}
