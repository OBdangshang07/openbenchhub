package io.openbenchhub.storage;

import io.openbenchhub.common.BaseEntity;
import jakarta.persistence.*;

@Entity @Table(name = "assets")
public class Asset extends BaseEntity {
    @Column(length = 36, nullable = false) public String ownerId;
    @Column(length = 160, nullable = false) public String filename;
    @Column(length = 100, nullable = false) public String mediaType;
    @Column(length = 64, nullable = false) public String sha256;
    @Column(nullable = false) public long sizeBytes;
    public Long storageBytes;
    @Column(length = 20, nullable = false) public String purpose;
    @Column(nullable = false) public boolean staticSite = false;
}
