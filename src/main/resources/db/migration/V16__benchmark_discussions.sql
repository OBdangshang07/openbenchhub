-- Community discussion is mutable metadata, outside immutable benchmark manifests/artifacts.
CREATE TABLE benchmark_comments (
    id varchar(36) PRIMARY KEY,
    benchmark_id varchar(36) NOT NULL,
    author_id varchar(36) NOT NULL,
    version_id varchar(36),
    reply_to_id varchar(36),
    body text NOT NULL,
    status varchar(16) NOT NULL DEFAULT 'VISIBLE',
    created_at datetime(6) NOT NULL,
    deleted_at datetime(6),
    deleted_by varchar(36),
    INDEX ix_benchmark_discussion(benchmark_id,created_at,id),
    INDEX ix_comment_author(author_id,created_at),
    FOREIGN KEY(benchmark_id) REFERENCES benchmarks(id),
    FOREIGN KEY(author_id) REFERENCES user_accounts(id),
    FOREIGN KEY(version_id) REFERENCES benchmark_versions(id),
    FOREIGN KEY(reply_to_id) REFERENCES benchmark_comments(id),
    FOREIGN KEY(deleted_by) REFERENCES user_accounts(id),
    CONSTRAINT ck_comment_status CHECK(status IN ('VISIBLE','DELETED'))
) ENGINE=InnoDB;
