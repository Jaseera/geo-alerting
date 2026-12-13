package dev.geofence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Table {@code app_secret} (V1): runtime-generated secrets shared by all instances (the token signing
 *  key). Created on first start by AppSecretRepository; never in an image or the repository. */
@Entity
@Table(name = "app_secret")
public class AppSecret {

    @Id
    @Column(name = "name", length = 64)
    private String name;

    @Column(name = "value", nullable = false, length = 256)
    private String value;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AppSecret() {
        // for JPA
    }

    public String getName() { return name; }
    public String getValue() { return value; }
    public Instant getCreatedAt() { return createdAt; }
}
