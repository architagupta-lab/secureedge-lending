package in.secureedge.lending.platform.product.service;

import in.secureedge.lending.platform.product.repository.ProductJdbcRepository;
import in.secureedge.lending.platform.product.dto.ProductCommand;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.product.api.ProductApi;
import in.secureedge.lending.platform.product.api.ProductDto;
import in.secureedge.lending.platform.product.model.LoanProduct;
import in.secureedge.lending.platform.product.repository.LoanProductRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Product lookup (ProductApi) and admin maintenance of product versions. */
@Service
@RequiredArgsConstructor
public class ProductService implements ProductApi {

    private static final Set<String> ROUNDINGS = Set.of("NONE", "NEAREST_RUPEE", "UP_RUPEE");

    private final LoanProductRepository products;
    private final ProductJdbcRepository productJdbcRepository;
    private final in.secureedge.lending.platform.product.repository.ChargeTypeJdbcRepository chargeTypes;
    private final AuditApi audit;

    @Override
    @Transactional(readOnly = true)
    public Optional<ProductDto> findEffective(String code, LocalDate onDate) {
        return products.findEffective(code, onDate).map(ProductService::toDto);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ProductDto> findById(Long id) {
        return products.findById(id).map(ProductService::toDto);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ChargeDto> findCharge(String productCode, String chargeCode) {
        return productJdbcRepository.findActiveCharge(productCode, chargeCode).stream().findFirst();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ChargeTypeDto> chargeType(String code) {
        return chargeTypes.find(code);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ChargeTypeDto> chargeTypeForDocument(String documentType) {
        return chargeTypes.findActiveForDocument(documentType);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> chargeCodesAt(String levyPoint) {
        return chargeTypes.activeCodesAt(levyPoint);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ScheduleLine> scheduleOfCharges(String productCode) {
        return chargeTypes.scheduleOfCharges(productCode).stream().map(r -> new ScheduleLine(
                (String) r.get("charge_code"), (String) r.get("name"), (String) r.get("description"),
                (String) r.get("levy_point"), (String) r.get("calc_type"), (java.math.BigDecimal) r.get("value"),
                (java.math.BigDecimal) r.get("min_amount"), (java.math.BigDecimal) r.get("max_amount"),
                Boolean.TRUE.equals(r.get("gst_applicable")))).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RateTerms> rateTerms(Long productId) {
        return products.findById(productId).map(p -> new RateTerms(p.getInterestType().name(), p.getBenchmark(), p.getSpread()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BenchmarkRate> benchmarkRate(String benchmark, LocalDate onDate) {
        return productJdbcRepository.findBenchmarkRate(benchmark, onDate);
    }

    @Transactional(readOnly = true)
    public List<ProductDto> listAll() {
        return products.findAllByOrderByCodeAscEffectiveFromDesc().stream().map(ProductService::toDto).toList();
    }

    @Transactional
    public ProductDto create(ProductCommand cmd) {
        validate(cmd);
        if (products.existsByCodeAndEffectiveFrom(cmd.code(), cmd.effectiveFrom())) {
            throw new BusinessException("PRD-101", "A version of this product already starts on that date");
        }
        LoanProduct p = new LoanProduct(cmd.code(), cmd.effectiveFrom());
        applyTo(p, cmd);
        products.save(p);
        ProductDto dto = toDto(p);
        audit.record("CFG_LOAN_PRODUCT", p.getId(), "CREATE", null, dto);
        return dto;
    }

    @Transactional
    public ProductDto update(Long id, ProductCommand cmd) {
        validate(cmd);
        LoanProduct p = products.findById(id).orElseThrow(() -> new NotFoundException("PRD-404", "Product not found"));
        if (!p.getCode().equals(cmd.code()) || !p.getEffectiveFrom().equals(cmd.effectiveFrom())) {
            throw new BusinessException("PRD-102",
                    "Code and effective-from cannot change; create a new product version instead");
        }
        ProductDto before = toDto(p);
        applyTo(p, cmd);
        ProductDto after = toDto(p);
        audit.record("CFG_LOAN_PRODUCT", p.getId(), "UPDATE", before, after);
        return after;
    }

    private static void validate(ProductCommand c) {
        if (c.minAmount().compareTo(c.maxAmount()) > 0) {
            throw new BusinessException("PRD-103", "Minimum amount cannot exceed maximum amount");
        }
        if (c.minTenureMonths() > c.maxTenureMonths()) {
            throw new BusinessException("PRD-104", "Minimum tenure cannot exceed maximum tenure");
        }
        if (!ROUNDINGS.contains(c.emiRounding())) {
            throw new BusinessException("PRD-105", "emiRounding must be one of " + ROUNDINGS);
        }
        if (c.secured() && c.maxLtv() == null) {
            throw new BusinessException("PRD-107", "Secured products need a maximum LTV");
        }
        if (c.effectiveTo() != null && c.effectiveTo().isBefore(c.effectiveFrom())) {
            throw new BusinessException("PRD-106", "effectiveTo cannot be before effectiveFrom");
        }
    }

    private static void applyTo(LoanProduct p, ProductCommand c) {
        p.apply(c.name(), LoanProduct.Category.valueOf(c.category()), c.secured(), c.minAmount(), c.maxAmount(),
                c.minTenureMonths(), c.maxTenureMonths(), LoanProduct.InterestType.valueOf(c.interestType()),
                LoanProduct.InterestMethod.valueOf(c.interestMethod()), c.benchmark(), c.spread(), c.cardRate(),
                c.emiRounding(), c.effectiveTo(), c.active(), c.maxFoir(), c.maxLtv());
    }

    static ProductDto toDto(LoanProduct p) {
        return new ProductDto(p.getId(), p.getCode(), p.getName(), p.getCategory().name(), p.isSecured(),
                p.getMinAmount(), p.getMaxAmount(), p.getMinTenureMonths(), p.getMaxTenureMonths(),
                p.getInterestType().name(), p.getInterestMethod().name(), p.getBenchmark(), p.getSpread(),
                p.getCardRate(), p.getEmiRounding(),
                p.getEffectiveFrom(), p.getEffectiveTo(), p.isActive(), p.getMaxFoir(), p.getMaxLtv());
    }
}
