package com.sochen.service;

import com.sochen.domain.BillingRecord;
import com.sochen.domain.CheckoutPlan;
import com.sochen.domain.PricingPlan;
import com.sochen.domain.Subscription;
import com.sochen.domain.UsageQuota;
import com.sochen.dto.response.BillingHistoryItemDTO;
import com.sochen.dto.response.SubscriptionStatusDTO;
import com.sochen.dto.response.UsageQuotaDTO;
import com.sochen.exception.NotFoundException;
import com.sochen.repository.BillingRecordRepository;
import com.sochen.repository.CheckoutPlanRepository;
import com.sochen.repository.PricingPlanRepository;
import com.sochen.repository.SubscriptionRepository;
import com.sochen.repository.UsageQuotaRepository;
import com.sochen.util.DisplayFormatter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Service
public class SubscriptionService {
    //sabit özellik listesi
    private static final List<String> DEFAULT_FEATURES = List.of(
            "Tüm premium içeriklere sınırsız erişim",
            "Offline içerik indirme",
            "HD kalitede video izleme",
            "Öncelikli müşteri desteği"
    );
    //Repositoryler
    //Dependency Injection ile nesneler içeri alınır
    private final SubscriptionRepository subscriptionRepository;
    private final BillingRecordRepository billingRepository;
    private final UsageQuotaRepository usageRepository;
    private final PricingPlanRepository pricingRepo;
    private final CheckoutPlanRepository checkoutRepo;

    public SubscriptionService(SubscriptionRepository subscriptionRepository,
                               BillingRecordRepository billingRepository,
                               UsageQuotaRepository usageRepository,
                               PricingPlanRepository pricingRepo,
                               CheckoutPlanRepository checkoutRepo) {
        this.subscriptionRepository = subscriptionRepository;
        this.billingRepository = billingRepository;
        this.usageRepository = usageRepository;
        this.pricingRepo = pricingRepo;
        this.checkoutRepo = checkoutRepo;
    }
    //getStatus: Kullanıcının mevcut abonelik durumunu çeker.
    //Sistem çökmesin diye varsayılan olarak "Ücretsiz" plan döner.
    @Transactional(readOnly = true)
    public SubscriptionStatusDTO getStatus(Long userId) {
        return subscriptionRepository.findByUserId(userId)
                .map(this::toStatusDto)
                .orElseGet(() -> new SubscriptionStatusDTO(
                        "Ücretsiz",
                        BigDecimal.ZERO,
                        false,
                        DisplayFormatter.formatTurkishLongDate(LocalDate.now().plusMonths(1)),
                        DEFAULT_FEATURES));
    }
    //listBilling: Kullanıcının fatura geçmişini listeler.
    @Transactional(readOnly = true)
    public List<BillingHistoryItemDTO> listBilling(Long userId) {
        return billingRepository.findAllByUserIdOrderByBillingDateDesc(userId).stream()
                .map(this::toBillingDto)
                .toList();
    }
    //getUsage: Kullanıcının limitlerini (kota) kontrol eder.
    @Transactional(readOnly = true)
    public UsageQuotaDTO getUsage(Long userId) {
        UsageQuota quota = usageRepository.findByUserId(userId)
                .orElseGet(() -> UsageQuota.builder()
                        .userId(userId)
                        .apiCallsUsed(0)
                        .apiCallsLimit(10_000)
                        .storageUsedGb(0)
                        .storageLimitGb(100)
                        .teamMembersUsed(1)
                        .teamMembersLimit(15)
                        .build());
        return new UsageQuotaDTO(
                quota.getApiCallsUsed(),
                quota.getApiCallsLimit(),
                quota.getStorageUsedGb(),
                quota.getStorageLimitGb(),
                quota.getTeamMembersUsed(),
                quota.getTeamMembersLimit()
        );
    }
    //cancel: Aboneliği iptal eder.
    @Transactional
    public void cancel(Long userId) {
        subscriptionRepository.findByUserId(userId).ifPresent(sub -> {
            sub.setActive(false);
        });
    }
    //activatePlan: Yeni bir abonelik paketini başlatır veya var olanı günceller.
    @Transactional
    public Subscription activatePlan(Long userId, String planId) {
        ResolvedPlan resolved = resolvePlan(planId);
        Subscription sub = subscriptionRepository.findByUserId(userId)
                .orElseGet(() -> Subscription.builder()
                        .userId(userId)
                        .build());
        sub.setPlanId(planId);
        sub.setPlanName(resolved.name);
        sub.setPrice(resolved.price);
        sub.setActive(true);
        sub.setNextBillingDate("yearly".equalsIgnoreCase(planId)
                ? LocalDate.now().plusYears(1)
                : LocalDate.now().plusMonths(1));
        return subscriptionRepository.save(sub);
    }
    //toStatusDto: Veritabanı nesnesini (Entity), kullanıcıya sunulacak veri modeline (DTO) dönüştürür.
    public SubscriptionStatusDTO toStatusDto(Subscription sub) {
        return new SubscriptionStatusDTO(
                sub.getPlanName(),
                sub.getPrice(),
                sub.isActive(),
                DisplayFormatter.formatTurkishLongDate(sub.getNextBillingDate()),
                DEFAULT_FEATURES
        );
    }
    //toBillingDto: Fatura kayıtlarını okunabilir formata sokar.
    private BillingHistoryItemDTO toBillingDto(BillingRecord record) {
        return new BillingHistoryItemDTO(
                record.getId(),
                DisplayFormatter.formatDisplayDate(record.getBillingDate()),
                DisplayFormatter.formatCurrency(record.getAmount()),
                record.getPlanLabel(),
                record.getStatus()
        );
    }
    //resolvePlan: Plan ID'sine göre ilgili planın detaylarını (isim, fiyat) bulur.
    public ResolvedPlan resolvePlan(String planId) {
        Optional<PricingPlan> pricing = pricingRepo.findById(planId);
        if (pricing.isPresent()) {
            return new ResolvedPlan(pricing.get().getName(), pricing.get().getPrice());
        }
        Optional<CheckoutPlan> checkout = checkoutRepo.findById(planId);
        if (checkout.isPresent()) {
            return new ResolvedPlan(checkout.get().getName(), checkout.get().getPrice());
        }
        // Plan bulunamazsa hata fırlatır
        throw new NotFoundException("Plan bulunamadı: " + planId);
    }
    //İsim ve fiyat bilgisini bir arada tutar.
    public record ResolvedPlan(String name, BigDecimal price) {
    }
}
