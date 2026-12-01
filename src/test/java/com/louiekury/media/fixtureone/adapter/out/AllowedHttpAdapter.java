package com.louiekury.media.fixtureone.adapter.out;

import java.net.http.HttpClient;

public class AllowedHttpAdapter {
    HttpClient client() {
        return HttpClient.newHttpClient();
    }
}
