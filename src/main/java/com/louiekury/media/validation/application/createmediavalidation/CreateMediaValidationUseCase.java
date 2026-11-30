package com.louiekury.media.validation.application.createmediavalidation;

import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.validation.application.model.ValidatedMedia;
import java.io.InputStream;
import java.io.OutputStream;

public interface CreateMediaValidationUseCase {
    ValidatedMedia createMediaValidation(MediaUsage usage, String filename, String contentType,
                                         InputStream input, OutputStream stagedOutput);
}
