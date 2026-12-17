package com.freesia.system.dashboard.internal.product.controller;

import com.freesia.common.result.R;
import com.freesia.system.dashboard.internal.product.dto.ProductInfo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "dashboard.message.openapi.product-info.tag")
class ProductInfoController {
    private final ProductInfo info;

    ProductInfoController(@Value("${freesia.product.name}") String productName,
                          @Value("${freesia.product.admin-name}") String adminName,
                          @Value("${freesia.product.version}") String version) {
        this.info = new ProductInfo(productName, adminName, version);
    }

    @Operation(summary = "dashboard.message.openapi.product-info.product")
    @GetMapping("/api/product")
    R<ProductInfo> product() {
        return R.ok(info);
    }
}
