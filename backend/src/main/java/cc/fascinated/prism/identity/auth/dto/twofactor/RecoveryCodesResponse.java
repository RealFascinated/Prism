package cc.fascinated.prism.identity.auth.dto.twofactor;

import java.util.List;

public record RecoveryCodesResponse(List<String> recoveryCodes) {
}
