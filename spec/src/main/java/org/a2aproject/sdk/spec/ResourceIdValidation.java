package org.a2aproject.sdk.spec;

import org.a2aproject.sdk.util.Assert;
import org.jspecify.annotations.Nullable;

final class ResourceIdValidation {
    private ResourceIdValidation() {
    }

    static String check(String name, @Nullable String id) {
        try {
            return Assert.checkResourceId(name, id);
        } catch (IllegalArgumentException e) {
            throw new InvalidParamsError(e.getMessage());
        }
    }
}
