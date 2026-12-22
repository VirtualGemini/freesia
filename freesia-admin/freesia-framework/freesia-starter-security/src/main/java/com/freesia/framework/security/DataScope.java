package com.freesia.framework.security;

import java.util.UUID;

/** Optional row authorization. Resolve once per operation, inside the protected transaction. */
public interface DataScope {
    /** Requires the function and unions only the active roles that supply it. */
    DataRange resolve(UUID actor, String permission);
}
