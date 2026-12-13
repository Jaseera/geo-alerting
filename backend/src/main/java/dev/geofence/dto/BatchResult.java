package dev.geofence.dto;

import java.util.List;

public record BatchResult(int received, int accepted, int duplicates, int rejected, List<LineRejection> rejections) {

    public record LineRejection(int line, String code, String detail) {
    }
}
