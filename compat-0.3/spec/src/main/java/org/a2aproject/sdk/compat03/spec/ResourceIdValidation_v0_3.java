package org.a2aproject.sdk.compat03.spec;

import org.a2aproject.sdk.util.Assert;
import org.jspecify.annotations.Nullable;

final class ResourceIdValidation_v0_3 {
    private ResourceIdValidation_v0_3() {
    }

    static String check(String name, @Nullable String id) {
        try {
            return Assert.checkResourceId(name, id);
        } catch (IllegalArgumentException e) {
            throw new InvalidParamsError_v0_3(e.getMessage());
        }
    }
}
