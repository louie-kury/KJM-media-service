package com.louiekury.media.storage.application.port.out;

import java.io.InputStream;

public interface GetMediaObjectPort {
    /**
     * 객체 부재 또는 저장소 요청 실패 시 StorageException을 던집니다.
     * 반환 후 읽기 오류는 IOException으로 전달되며, 호출자는 완료·중단·실패 시 스트림을 닫아야 합니다.
     */
    InputStream getMediaObject(String key);
}
