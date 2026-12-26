package io.openbenchhub.auth;

import io.openbenchhub.common.BaseEntity;
import jakarta.persistence.*;

@Entity @Table(name = "user_accounts")
public class UserAccount extends BaseEntity {
    @Column(length = 64, nullable = false, unique = true) public String login;
    @Column(length = 160, nullable = false) public String displayName;
    @Column(length = 100, nullable = false) public String passwordHash;
    @Column(length = 16, nullable = false) public String role = "USER";
    @Column(nullable = false) public boolean disabled = false;
    @Column(length=16,nullable=false) public String trustLevel="NEW";
    @Column(nullable=false) public boolean votesExcluded=false;
}
