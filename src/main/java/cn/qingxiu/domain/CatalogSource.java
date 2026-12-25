package cn.qingxiu.domain;

/** Curated source registry row (bibliographic evidence and license). */
public final class CatalogSource {
    private final String id, title, publisher, url, locator, verifiedAt, license;

    public CatalogSource(String id, String title, String publisher, String url, String locator, String verifiedAt, String license) {
        this.id = id;
        this.title = title;
        this.publisher = publisher;
        this.url = url;
        this.locator = locator;
        this.verifiedAt = verifiedAt;
        this.license = license;
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getPublisher() { return publisher; }
    public String getUrl() { return url; }
    public String getLocator() { return locator; }
    public String getVerifiedAt() { return verifiedAt; }
    public String getLicense() { return license; }
}
