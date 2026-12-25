package cn.qingxiu.domain;

import java.util.List;
import java.util.Map;

/** Immutable catalog projection produced by a CatalogRepository adapter. */
public record CatalogSnapshot(List<CatalogSource> sources,
                              List<CatalogEntry> records,
                              List<CatalogEntry> assets,
                              List<CatalogEntry> workbenchAssets,
                              List<CatalogPlate> plates,
                              Map<String, Integer> assetFigures,
                              String version) { }
