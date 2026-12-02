# JDBC Mapping performance baseline

SJF4J **CompiledJdbcMapper** versus **Spring JDBC**, **MyBatis**, and **Jdbi** for
`ResultSet`-to-Java-object mapping. The benchmark measures JDBC row traversal
and object materialization, **not SQL execution, connection acquisition, or
network I/O**. The workload is
[`JdbcFullBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/mapping/JdbcFullBenchmark.java).

## Workload

The **Customer Account** fixture has 12 scalar columns, mapped to three target
shapes: JavaBean (POJO), Java Record, and `Map<String, Object>`.

| SQL column | Java property | Java type |
| --- | --- | --- |
| id | id | long |
| user_name | userName | String |
| email | email | String |
| phone | phone | String |
| age | age | int |
| active | active | boolean |
| balance | balance | BigDecimal |
| login_count | loginCount | int |
| score | score | double |
| city | city | String |
| created_at | createdAt | LocalDateTime |
| updated_at | updatedAt | LocalDateTime |

All scalar values are non-null. SQL `TIMESTAMP` maps to `LocalDateTime`
without timezone conversion. SQL aliases use snake_case; SJF4J applies
`ColumnNamingPolicy.INSENSITIVE_SNAKE`, Spring applies its bean/constructor
matching, and MyBatis Auto enables underscore-to-camel-case matching.
No nested object graph, custom codec or JOJO dynamic property is included.

Every implementation consumes **1 / 10 / 1,000 / 100,000 rows**, returning an
equivalent fully materialized `List`:

- **List:** the mapper consumes the full `ResultSet` and builds the List.
  SJF4J's generated List code prepares a `JdbcRowMapper<T>` once and reuses it
  for every row.
- **Row:** the benchmark owns the `ResultSet.next()` loop and List collection.
  SJF4J prepares `JdbcRowMapper<T>` from `ResultSetMetaData` once per
  invocation, then calls `map(rs)`; Spring uses `RowMapper.mapRow(rs, rowNum)`.
  Preparation is included in the timed operation.
- **MyBatis:** Auto and Explicit map to Lists using `DefaultResultSetHandler`;
  Cursor iterates a MyBatis cursor into a List. There is no equivalent
  direct MyBatis RowMapper case or Record comparison.
- **Jdbi:** POJO uses `BeanMapper`, Record uses `ConstructorMapper`, and Map
  uses `MapMapper`. List consumes the existing ResultSet via
  `ResultIterable.of(...).list()` (including its normal close lifecycle).
  Row calls `specialize(rs, ctx)` once per ResultSet inside the timed method,
  then `map(rs, ctx)` for every row. The statement context is created in
  invocation setup only for Jdbi methods; no Jdbi SQL execution is timed.

## Comparison dependency versions

**SJF4J version:** `v1.5.5-SNAPSHOT`.

| Component | Version | Benchmark implementation |
| --- | --- | --- |
| Spring JDBC | `6.2.19` | `BeanPropertyRowMapper`, `DataClassRowMapper`, `ColumnMapRowMapper`, `RowMapperResultSetExtractor` |
| MyBatis | `3.5.19` | `DefaultResultSetHandler`, Auto/Explicit ResultMap and Cursor |
| Jdbi | `3.55.0` | `BeanMapper`, `ConstructorMapper`, `MapMapper`, `ResultIterable` |
| H2 | `2.5.252` | In-memory JDBC ResultSet provider |
| JMH | `1.37` | Benchmark harness |

These are testbench dependencies in
[`sjf4j-testbench/build.gradle.kts`](../../sjf4j-testbench/build.gradle.kts),
not SJF4J production dependencies.


## Code examples

Core calls for the POJO workload (initialization/configuration omitted):

**Spring JDBC**

```java
RowMapper<AccountBean> mapper = BeanPropertyRowMapper.newInstance(AccountBean.class);
List<AccountBean> result = new RowMapperResultSetExtractor<>(mapper).extractData(rs);
```

**MyBatis**

```java
// A configured DefaultResultSetHandler with an Auto or Explicit ResultMap.
List<AccountBean> result = (List<AccountBean>) handler.handleResultSets(select);
```

**Jdbi**

```java
RowMapper<AccountBean> mapper = BeanMapper.of(AccountBean.class);
List<AccountBean> result = ResultIterable.of(() -> rs, mapper, ctx).list();
```

**SJF4J Compiled**

```java
@CompiledJdbcMapper
interface AccountMapper {
    AccountMapper INSTANCE = CompiledInstances.create(AccountMapper.class);

    List<AccountBean> beans(ResultSet rs);
}

List<AccountBean> result = AccountMapper.INSTANCE.beans(rs);
```

Spring mappers/extractors and MyBatis handlers are constructed outside timed
methods. MyBatis's internal handler is invoked directly, not via a full
`SqlSession` query.

## CPU baseline index

| CPU | Group | Latest accepted report | JDK |
| --- | --- | --- | --- |
| AMD EPYC 7763 | POJO, Record | [2026-12-02](jdbc-mapping/2026-12-02-v1.5.5-snapshot.md) | Temurin 25.0.5.1+2 |
| AMD EPYC 7763 | Map | [2026-11-27](jdbc-mapping/2026-11-27-v1.5.3-snapshot.md) | Temurin 25.0.5.1+2 |
| Intel Xeon 6975P-C | POJO, Record | [2026-11-13](jdbc-mapping/2026-11-13-v1.5.1-snapshot.md) | Temurin 25.0.5+8 |
| Intel Xeon 6975P-C | Map | [2026-12-02](jdbc-mapping/2026-12-02-v1.5.5-snapshot.md) | Temurin 25.0.5.1+2 |

Compare within-run competitor / Compiled ratios against the accepted baseline
for the exact CPU **and group**. The latest published run uses mixed CPU models
and supersedes only the groups listed under its date; older reports remain
available as historical references.

## JVM — Temurin JDK 25

### Results — v1.5.5-SNAPSHOT (2026-12-02)

**Full JMH · 92/92 benchmark entries · 3 independent forks · Best 2 Mean.**

[Detailed Full report and regression review](jdbc-mapping/2026-12-02-v1.5.5-snapshot.md) ·
[GitHub Actions Full run #46789245069](https://github.com/sjf4j-projects/sjf4j/actions/runs/46789245069) ·
[Original report, raw JMH JSON, logs and runner details](https://github.com/sjf4j-projects/sjf4j/actions/runs/46789245069/artifacts/15562138424) ·
[Source commit `917c27a`](https://github.com/sjf4j-projects/sjf4j/commit/917c27af29373b98421df412ecb50022cb764b98).

Temurin **25.0.5.1+2**, shared GitHub-hosted Ubuntu 24.04 runners with four
visible logical CPUs each, unrestricted affinity.

| Group | CPU | Cases |
| --- | --- | ---: |
| POJO | AMD EPYC 7763 | 36 |
| Record | AMD EPYC 7763 | 24 |
| Map | Intel Xeon 6975P-C | 32 |

The primary performance metrics are **Spring / Compiled**, **MyBatis / Compiled**,
and **Jdbi / Compiled**; above 1× favors SJF4J. Latency (µs/op) measures
mapping the entire ResultSet using independent Best 2 Mean of three forks.
Allocation (B/op) is the untrimmed JMH GC score.

#### Spring JDBC

POJO uses `BeanPropertyRowMapper`; Record uses `DataClassRowMapper`; Map uses `ColumnMapRowMapper`. Both List and Row modes are measured.

**Latency (µs/op, lower is better).** Best 2 Mean across 3 forks.

| Case | Rows | Spring | Compiled | Spring / Compiled |
| --- | ---: | ---: | ---: | ---: |
| POJO / List | 1 | 2.081 | 1.115 | 1.87× |
| POJO / List | 10 | 19.081 | 2.281 | 8.37× |
| POJO / List | 1,000 | 1,951.924 | 132.040 | 14.78× |
| POJO / List | 100,000 | 230,745.757 | 15,823.637 | 14.58× |
| POJO / Row | 1 | 2.087 | 1.114 | 1.87× |
| POJO / Row | 10 | 18.997 | 2.267 | 8.38× |
| POJO / Row | 1,000 | 1,929.500 | 135.033 | 14.29× |
| POJO / Row | 100,000 | 209,748.652 | 16,000.713 | 13.11× |
| Record / List | 1 | 14.874 | 1.117 | 13.32× |
| Record / List | 10 | 149.615 | 2.454 | 60.98× |
| Record / List | 1,000 | 15,096.880 | 146.853 | 102.80× |
| Record / List | 100,000 | 1,607,030.733 | 17,005.253 | 94.50× |
| Record / Row | 1 | 14.814 | 1.155 | 12.83× |
| Record / Row | 10 | 145.498 | 2.548 | 57.11× |
| Record / Row | 1,000 | 15,236.248 | 143.993 | 105.81× |
| Record / Row | 100,000 | 1,517,222.710 | 17,259.130 | 87.91× |
| Map / List | 1 | 0.448 | 0.318 | 1.41× |
| Map / List | 10 | 4.233 | 1.766 | 2.40× |
| Map / List | 1,000 | 402.050 | 163.422 | 2.46× |
| Map / List | 100,000 | 54,043.640 | 26,909.843 | 2.01× |
| Map / Row | 1 | 0.460 | 0.322 | 1.43× |
| Map / Row | 10 | 4.173 | 1.775 | 2.35× |
| Map / Row | 1,000 | 401.648 | 159.908 | 2.51× |
| Map / Row | 100,000 | 53,031.503 | 26,713.579 | 1.99× |

**Allocation (B/op, lower is better).** Untrimmed JMH allocation; ratios compare bytes, not time.

| Case | Rows | Spring | Compiled | Spring / Compiled |
| --- | ---: | ---: | ---: | ---: |
| POJO / List | 1 | 6,016 | 4,379 | 1.37× |
| POJO / List | 10 | 28,193 | 6,323 | 4.46× |
| POJO / List | 1,000 | 2,515,614 | 235,299 | 10.69× |
| POJO / List | 100,000 | 308,880,224 | 22,885,027 | 13.50× |
| POJO / Row | 1 | 6,016 | 4,379 | 1.37× |
| POJO / Row | 10 | 28,182 | 6,323 | 4.46× |
| POJO / Row | 1,000 | 2,515,612 | 235,300 | 10.69× |
| POJO / Row | 100,000 | 251,280,222 | 22,885,041 | 10.98× |
| Record / List | 1 | 15,417 | 4,379 | 3.52× |
| Record / List | 10 | 121,868 | 6,349 | 19.19× |
| Record / List | 1,000 | 11,820,635 | 235,305 | 50.24× |
| Record / List | 100,000 | 1,181,716,338 | 22,885,096 | 51.64× |
| Record / Row | 1 | 15,417 | 4,379 | 3.52× |
| Record / Row | 10 | 122,188 | 6,323 | 19.32× |
| Record / Row | 1,000 | 11,820,635 | 235,305 | 50.24× |
| Record / Row | 100,000 | 1,181,716,338 | 22,885,125 | 51.64× |
| Map / List | 1 | 4,859 | 4,445 | 1.09× |
| Map / List | 10 | 16,235 | 10,840 | 1.50× |
| Map / List | 1,000 | 1,315,507 | 763,639 | 1.72× |
| Map / List | 100,000 | 131,274,912 | 76,073,901 | 1.73× |
| Map / Row | 1 | 4,859 | 4,440 | 1.09× |
| Map / Row | 10 | 16,230 | 10,859 | 1.49× |
| Map / Row | 1,000 | 1,315,523 | 763,629 | 1.72× |
| Map / Row | 100,000 | 131,274,872 | 76,073,868 | 1.73× |

#### MyBatis

Auto and Explicit use `DefaultResultSetHandler`; Cursor results are fully collected into a List. No MyBatis Record or direct RowMapper case.

**Latency (µs/op, lower is better).** Best 2 Mean across 3 forks.

| Case | Rows | MyBatis | Compiled | MyBatis / Compiled |
| --- | ---: | ---: | ---: | ---: |
| POJO / Auto / List | 1 | 5.632 | 1.115 | 5.05× |
| POJO / Explicit / List | 1 | 3.081 | 1.115 | 2.76× |
| POJO / Cursor / List | 1 | 5.684 | 1.115 | 5.10× |
| POJO / Auto / List | 10 | 13.760 | 2.281 | 6.03× |
| POJO / Explicit / List | 10 | 15.862 | 2.281 | 6.96× |
| POJO / Cursor / List | 10 | 14.179 | 2.281 | 6.22× |
| POJO / Auto / List | 1,000 | 944.072 | 132.040 | 7.15× |
| POJO / Explicit / List | 1,000 | 1,423.838 | 132.040 | 10.78× |
| POJO / Cursor / List | 1,000 | 1,011.462 | 132.040 | 7.66× |
| POJO / Auto / List | 100,000 | 107,712.030 | 15,823.637 | 6.81× |
| POJO / Explicit / List | 100,000 | 156,468.811 | 15,823.637 | 9.89× |
| POJO / Cursor / List | 100,000 | 110,128.381 | 15,823.637 | 6.96× |
| Map / Explicit / List | 1 | 1.725 | 0.318 | 5.42× |
| Map / Cursor / List | 1 | 1.737 | 0.318 | 5.46× |
| Map / Explicit / List | 10 | 8.407 | 1.766 | 4.76× |
| Map / Cursor / List | 10 | 8.159 | 1.766 | 4.62× |
| Map / Explicit / List | 1,000 | 758.915 | 163.422 | 4.64× |
| Map / Cursor / List | 1,000 | 776.923 | 163.422 | 4.75× |
| Map / Explicit / List | 100,000 | 88,944.409 | 26,909.843 | 3.31× |
| Map / Cursor / List | 100,000 | 89,935.962 | 26,909.843 | 3.34× |

**Allocation (B/op, lower is better).** Untrimmed JMH allocation; ratios compare bytes, not time.

| Case | Rows | MyBatis | Compiled | MyBatis / Compiled |
| --- | ---: | ---: | ---: | ---: |
| POJO / Auto / List | 1 | 11,515 | 4,379 | 2.63× |
| POJO / Explicit / List | 1 | 7,803 | 4,379 | 1.78× |
| POJO / Cursor / List | 1 | 11,430 | 4,379 | 2.61× |
| POJO / Auto / List | 10 | 20,331 | 6,323 | 3.22× |
| POJO / Explicit / List | 10 | 22,190 | 6,323 | 3.51× |
| POJO / Cursor / List | 10 | 20,011 | 6,323 | 3.16× |
| POJO / Auto / List | 1,000 | 786,501 | 235,299 | 3.34× |
| POJO / Explicit / List | 1,000 | 1,534,459 | 235,299 | 6.52× |
| POJO / Cursor / List | 1,000 | 914,470 | 235,299 | 3.89× |
| POJO / Auto / List | 100,000 | 108,085,473 | 22,885,027 | 4.72× |
| POJO / Explicit / List | 100,000 | 170,480,897 | 22,885,027 | 7.45× |
| POJO / Cursor / List | 100,000 | 108,085,442 | 22,885,027 | 4.72× |
| Map / Explicit / List | 1 | 7,720 | 4,445 | 1.74× |
| Map / Cursor / List | 1 | 7,627 | 4,445 | 1.72× |
| Map / Explicit / List | 10 | 23,832 | 10,840 | 2.20× |
| Map / Cursor / List | 10 | 23,574 | 10,840 | 2.17× |
| Map / Explicit / List | 1,000 | 1,998,214 | 763,639 | 2.62× |
| Map / Cursor / List | 1,000 | 2,019,483 | 763,639 | 2.64× |
| Map / Explicit / List | 100,000 | 204,079,564 | 76,073,901 | 2.68× |
| Map / Cursor / List | 100,000 | 204,079,481 | 76,073,901 | 2.68× |

#### Jdbi

POJO uses `BeanMapper`; Record uses `ConstructorMapper`; Map uses `MapMapper`. List uses `ResultIterable.list()`; Row calls `specialize()` once per ResultSet inside the timed operation. Statement context creation is outside timing.

**Latency (µs/op, lower is better).** Best 2 Mean across 3 forks.

| Case | Rows | Jdbi | Compiled | Jdbi / Compiled |
| --- | ---: | ---: | ---: | ---: |
| POJO / List | 1 | 8.499 | 1.115 | 7.62× |
| POJO / List | 10 | 13.125 | 2.281 | 5.76× |
| POJO / List | 1,000 | 583.025 | 132.040 | 4.42× |
| POJO / List | 100,000 | 58,243.382 | 15,823.637 | 3.68× |
| POJO / Row | 1 | 8.060 | 1.114 | 7.24× |
| POJO / Row | 10 | 12.702 | 2.267 | 5.60× |
| POJO / Row | 1,000 | 578.266 | 135.033 | 4.28× |
| POJO / Row | 100,000 | 60,171.446 | 16,000.713 | 3.76× |
| Record / List | 1 | 27.465 | 1.117 | 24.59× |
| Record / List | 10 | 32.903 | 2.454 | 13.41× |
| Record / List | 1,000 | 623.752 | 146.853 | 4.25× |
| Record / List | 100,000 | 62,813.312 | 17,005.253 | 3.69× |
| Record / Row | 1 | 27.244 | 1.155 | 23.59× |
| Record / Row | 10 | 32.508 | 2.548 | 12.76× |
| Record / Row | 1,000 | 604.364 | 143.993 | 4.20× |
| Record / Row | 100,000 | 62,280.003 | 17,259.130 | 3.61× |
| Map / List | 1 | 0.864 | 0.318 | 2.71× |
| Map / List | 10 | 2.449 | 1.766 | 1.39× |
| Map / List | 1,000 | 172.049 | 163.422 | 1.05× |
| Map / List | 100,000 | 26,405.541 | 26,909.843 | 0.98× |
| Map / Row | 1 | 0.623 | 0.322 | 1.93× |
| Map / Row | 10 | 2.090 | 1.775 | 1.18× |
| Map / Row | 1,000 | 166.282 | 159.908 | 1.04× |
| Map / Row | 100,000 | 27,087.651 | 26,713.579 | 1.01× |

**Allocation (B/op, lower is better).** Untrimmed JMH allocation; ratios compare bytes, not time.

| Case | Rows | Jdbi | Compiled | Jdbi / Compiled |
| --- | ---: | ---: | ---: | ---: |
| POJO / List | 1 | 18,854 | 4,379 | 4.31× |
| POJO / List | 10 | 21,579 | 6,323 | 3.41× |
| POJO / List | 1,000 | 354,522 | 235,299 | 1.51× |
| POJO / List | 100,000 | 33,692,285 | 22,885,027 | 1.47× |
| POJO / Row | 1 | 18,248 | 4,379 | 4.17× |
| POJO / Row | 10 | 20,873 | 6,323 | 3.30× |
| POJO / Row | 1,000 | 354,003 | 235,300 | 1.50× |
| POJO / Row | 100,000 | 33,691,655 | 22,885,041 | 1.47× |
| Record / List | 1 | 45,135 | 4,379 | 10.31× |
| Record / List | 10 | 51,055 | 6,349 | 8.04× |
| Record / List | 1,000 | 738,030 | 235,305 | 3.14× |
| Record / List | 100,000 | 66,520,587 | 22,885,096 | 2.91× |
| Record / Row | 1 | 45,068 | 4,379 | 10.29× |
| Record / Row | 10 | 50,607 | 6,323 | 8.00× |
| Record / Row | 1,000 | 747,999 | 235,305 | 3.18× |
| Record / Row | 100,000 | 66,519,771 | 22,885,125 | 2.91× |
| Map / List | 1 | 10,509 | 4,445 | 2.36× |
| Map / List | 10 | 16,894 | 10,840 | 1.56× |
| Map / List | 1,000 | 769,760 | 763,639 | 1.01× |
| Map / List | 100,000 | 76,080,398 | 76,073,901 | 1.00× |
| Map / Row | 1 | 9,803 | 4,440 | 2.21× |
| Map / Row | 10 | 16,200 | 10,859 | 1.49× |
| Map / Row | 1,000 | 769,202 | 763,629 | 1.01× |
| Map / Row | 100,000 | 76,079,609 | 76,073,868 | 1.00× |

#### Key findings

- **POJO List at 100,000 rows:** Compiled is **14.58×** faster than Spring,
  **6.81×** faster than MyBatis Auto, **9.89×** faster than MyBatis Explicit,
  and **3.68×** faster than Jdbi.
- **Record:** Compiled reaches **105.81×** against Spring's `DataClassRowMapper`
  (Row, 1,000 rows). Against Jdbi's `ConstructorMapper`, it reaches **24.59×**
  (List, one row), with **3.61–4.25×** speedups for 1,000–100,000 rows.
- **Map:** Jdbi and Compiled are close on large results (0.98–1.05× at
  1,000–100,000 rows). Compiled allocates essentially the same bytes as Jdbi
  at 100,000 rows. These Map implementations need not have identical key semantics.
- **Allocation at 100,000 rows:** Spring / Compiled List ratios are **13.50×**,
  **51.64×**, and **1.73×** for POJO, Record, and Map; Jdbi / Compiled List
  ratios are **1.47×**, **2.91×**, and **1.00×**, respectively.

**Fork stability:** Two cases exceed the 15% fork-spread threshold: Map Row
Spring (1 row, 1.20×) and POJO Row Jdbi (100,000 rows, 1.18×).

**Baseline review:** Accepted after source and bytecode review. H2 changed from
2.3.232 to 2.5.252; some Record and Map latency ratios decreased against their
same-CPU historical baselines. The 1.5.3 and 1.5.5 generated mapper bytecode is
identical for this fixture, and inspected H2 changes do not directly alter the
measured getter paths. The cause remains unresolved; no isolated H2 A/B was
performed. See the [dated report](jdbc-mapping/2026-12-02-v1.5.5-snapshot.md) for exact
historical ratio changes and limitations.

## Methodology and limitations

- Full profile: **3 forks**, **5 × 1s warmup**, **5 × 1s measurement**,
  one thread. The current 92 entries (68 in the historical suite 2) cover
  all model, mode, implementation and row-count
  combinations. Fork means are trimmed **independently for each latency case**;
  allocation is **not trimmed** or selected using latency forks.
- H2 tables are populated before measurement. A fresh `ResultSet` is opened
  in JMH Invocation setup and closed in teardown; SQL execution is outside
  timed mapping methods. The timed methods traverse the rows and materialize
  the full List. Invocation-level setup/teardown may affect allocation
  accounting and precision, particularly for one-row cases.
- Trial setup verifies the result size and fields of first/last rows for each
  benchmark path; missing or incorrect mappings fail setup.
- Spring's Map uses case-insensitive key lookup, unlike SJF4J's and MyBatis's
  Map implementations; Jdbi's Map semantics can also differ. This is a comparison of returned values rather than
  identical internal Map semantics.
- Shared runners are exploratory: no CPU model guard or affinity restriction
  was applied. Results are not end-to-end database/ORM query benchmarks.
  For regression claims, compare versions on the same controlled machine.

## Execute

```bash
./scripts/benchmark-jdbc-mapping.sh smoke
./scripts/benchmark-jdbc-mapping.sh quick
./scripts/benchmark-jdbc-mapping.sh full
./scripts/benchmark-jdbc-mapping.sh quick pojo
JDBC_SKIP_BUILD=1 ./scripts/benchmark-jdbc-mapping.sh smoke record

# Optional Linux CPU guard and core affinity:
JDBC_EXPECT_CPU_MODEL='Intel(R) Xeon(R) 6975P-C' ./scripts/benchmark-jdbc-mapping.sh full
JDBC_CPU_SET='1-2' ./scripts/benchmark-jdbc-mapping.sh quick map
```

| Setting | Smoke | Quick | Full |
| --- | --- | --- | --- |
| Forks | 0 | 1 | 3 |
| Warmup | 0 | 2 × 200ms | 5 × 1s |
| Measurement | 1 × 50ms | 2 × 200ms | 5 × 1s |
| Threads | 1 | 1 | 1 |
| Allocation profiler | No | Yes | Yes |
| Entries | 92 | 92 | 92 |

The launcher runs POJO, Record and Map groups sequentially, validating complete
JMH method/row coverage and raw fork data. Smoke checks correctness/completeness
rather than stable performance.

Local output is written under `build/performance/jdbc-mapping/<group>/`.
Aggregate a Full run using:

```bash
python3 scripts/analyze-jdbc-mapping-benchmark.py \
  build/performance/jdbc-mapping/pojo/jdbc-pojo.json \
  build/performance/jdbc-mapping/record/jdbc-record.json \
  build/performance/jdbc-mapping/map/jdbc-map.json \
  --output build/performance/jdbc-mapping/report.md
```

The [GitHub Actions JDBC Mapping Benchmark](https://github.com/sjf4j-projects/sjf4j/actions/workflows/jdbc-mapping-benchmark.yml)
runs POJO, Record and Map in parallel Ubuntu 24.04 jobs. Select only
`profile` (`smoke`, `quick`, `full`; default `smoke`). Pull requests run
Smoke. Each group records its own CPU and JDK; all competitors within a group
share the runner. Raw results and metadata are bundled; Full reports are
generated only when every group succeeds. CPU guard and affinity are local
script options only.
