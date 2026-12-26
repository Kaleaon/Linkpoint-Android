package app.linkpoint.viewer.search;

import androidx.annotation.NonNull;
import androidx.appsearch.annotation.Document;
import androidx.appsearch.app.AppSearchSchema.StringPropertyConfig;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * AppSearch document schema for a cached Second Life / OpenSimulator outfit folder, scoped to an
 * account-specific namespace and capped at {@code MAX_CACHED_OUTFITS = 128}.
 */
@Document(name = "LinkpointOutfit")
public final class OutfitAppSearchDocument {

    @Document.Namespace
    @NonNull
    private final String namespace;

    @Document.Id
    @NonNull
    private final String id;

    @Document.StringProperty(indexingType = StringPropertyConfig.INDEXING_TYPE_PREFIXES)
    @NonNull
    private final String name;

    @Document.StringProperty
    @NonNull
    private final String folderId;

    @Document.LongProperty
    private final long itemCount;

    @Document.BooleanProperty
    private final boolean pinned;

    @Document.StringProperty
    @NonNull
    private final String deepLinkUri;

    @Document.StringProperty(indexingType = StringPropertyConfig.INDEXING_TYPE_PREFIXES)
    @NonNull
    private final List<String> tags;

    public OutfitAppSearchDocument(
            @NonNull String namespace,
            @NonNull String id,
            @NonNull String name,
            @NonNull String folderId,
            long itemCount,
            boolean pinned,
            @NonNull String deepLinkUri,
            @NonNull List<String> tags) {
        this.namespace = namespace;
        this.id = id;
        this.name = name;
        this.folderId = folderId;
        this.itemCount = itemCount;
        this.pinned = pinned;
        this.deepLinkUri = deepLinkUri;
        this.tags = Collections.unmodifiableList(new ArrayList<>(tags));
    }

    @NonNull
    public String getNamespace() {
        return namespace;
    }

    @NonNull
    public String getId() {
        return id;
    }

    @NonNull
    public String getName() {
        return name;
    }

    @NonNull
    public String getFolderId() {
        return folderId;
    }

    public long getItemCount() {
        return itemCount;
    }

    public boolean isPinned() {
        return pinned;
    }

    @NonNull
    public String getDeepLinkUri() {
        return deepLinkUri;
    }

    @NonNull
    public List<String> getTags() {
        return tags;
    }
}
