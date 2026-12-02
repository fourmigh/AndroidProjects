# MovieDb

系列电影元数据模块。给定一部电影的中文标题，判断它属于哪个系列，并列出系列里的所有电影。

## 模块

| 模块 | 说明 |
|---|---|
| `series/`（`:series`） | TMDb 查询、标题清洗、本地缓存 |

对外只暴露：

```kotlin
val resolver = SeriesResolver(context, apiKey)

val series: Series? = resolver.resolve("疾速追杀")
```

```kotlin
data class Series(
    val tmdbId: Int,
    val name: String,
    val movies: List<SeriesMovie>,
)

data class SeriesMovie(
    val tmdbId: Int,
    val title: String,
    val originalTitle: String,
    val year: String,
)
```

`resolve` 返回 `null` 表示「不是系列电影」或「查不到」。

## 包结构

```
org.caojun.series
├── Models.kt          # Series / SeriesMovie
├── TmdbClient.kt      # TMDb：搜索、belongs_to_collection、合集详情
├── SeriesResolver.kt  # 标题清洗 + 缓存优先 + 调 TMDb
└── SeriesStore.kt     # SharedPreferences + JSON 缓存
```

## TMDb 访问

TMDb 官方域名 `api.themoviedb.org` 在国内经常连接超时；
本模块默认使用短域名：

```
https://api.tmdb.org
```

实测国内可直连。如果需要换镜像，改 `TmdbClient` 的 `baseUrl` 即可。

API key 不写进代码，由宿主传入。WebFilm 的接入方式：

```properties
# WebFilm/local.properties（已 gitignore）
tmdb.apiKey=你的API密钥
```

```kotlin
SeriesResolver(context, BuildConfig.TMDB_API_KEY)
```

申请地址：<https://www.themoviedb.org/settings/api>

## 标题清洗

站点标题经常带「HD 中字」「4K」「[电影解说]」等噪声，查询前会：

- 去掉括号内容；
- 去掉画质、语言、解说、预告等后缀；
- 合并空白。

清洗后的标题同时作为缓存 key。

## 缓存

- 使用 `SharedPreferences`（文件名 `movie_series`）+ JSON；
- 以清洗后的标题为 key，缓存整个 `Series`；
- 查不到的结果不缓存，下次会重新请求。

## 构建

```powershell
cd MovieDb
.\gradlew.bat :series:assembleDebug
```

宿主通过 `projectDir` 引用：

```kotlin
include(":series")
project(":series").projectDir = file("../MovieDb/series")
```

## 限制

- 只支持电影（`/search/movie`），电视剧 / 综艺不参与系列识别；
- 依赖 TMDb 数据，冷门片、别名、台译名可能查不到；
- 站点标题与 TMDb 标题差异过大时需要人工修正匹配规则。
