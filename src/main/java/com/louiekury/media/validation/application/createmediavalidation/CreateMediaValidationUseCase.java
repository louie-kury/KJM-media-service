package com.louiekury.media.validation.application.createmediavalidation;

import com.louiekury.media.validation.application.port.in.dto.CreateMediaValidationRequestDto;
import com.louiekury.media.validation.application.port.in.dto.CreateMediaValidationResultDto;

public interface CreateMediaValidationUseCase {
    CreateMediaValidationResultDto createMediaValidation(CreateMediaValidationRequestDto command);
}
