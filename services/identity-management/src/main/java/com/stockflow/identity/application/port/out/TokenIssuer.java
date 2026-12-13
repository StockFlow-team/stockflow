package com.stockflow.identity.application.port.out;

import com.stockflow.identity.application.port.in.IdentityUseCase.AccessToken;
import com.stockflow.identity.domain.model.Identity;

public interface TokenIssuer {
    AccessToken issue(Identity identity);
}
