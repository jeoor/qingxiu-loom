package cn.qingxiu.repository;

import cn.qingxiu.domain.CatalogSnapshot;

import java.io.IOException;

/**
 * Port for the active verified catalog. All page, REST, Agent and recognition entry points
 * read through one implementation; adapters must return the same domain snapshot shape.
 */
public interface CatalogRepository {
    CatalogSnapshot load() throws IOException;
}
