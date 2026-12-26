CREATE TABLE ranking_moderation (
  benchmark_id varchar(36) PRIMARY KEY,
  excluded boolean NOT NULL,
  reason varchar(2000) NOT NULL,
  updated_by varchar(36) NOT NULL,
  updated_at datetime(6) NOT NULL,
  FOREIGN KEY(benchmark_id) REFERENCES benchmarks(id),
  FOREIGN KEY(updated_by) REFERENCES user_accounts(id)
) ENGINE=InnoDB;
