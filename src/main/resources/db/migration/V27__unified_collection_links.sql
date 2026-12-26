CREATE TABLE collection_suite_links (
    collection_id varchar(36) PRIMARY KEY,
    suite_id varchar(36) NOT NULL UNIQUE,
    FOREIGN KEY (collection_id) REFERENCES collections(id),
    FOREIGN KEY (suite_id) REFERENCES benchmark_suites(id)
);
