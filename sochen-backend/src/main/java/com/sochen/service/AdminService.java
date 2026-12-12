package com.sochen.service;

import com.sochen.domain.DistributionRegion;
import com.sochen.domain.MonthlyMetric;
import com.sochen.domain.PendingContent;
import com.sochen.domain.Subscription;
import com.sochen.domain.SystemModule;
import com.sochen.domain.WeeklyDelivery;
import com.sochen.dto.response.AdminStatsDTO;
import com.sochen.dto.response.DistributionRegionDTO;
import com.sochen.dto.response.DistributionStatsDTO;
import com.sochen.dto.response.FinancialDataPointDTO;
import com.sochen.dto.response.ManagedUserDTO;
import com.sochen.dto.response.PendingContentDTO;
import com.sochen.dto.response.RevenueDataPointDTO;
import com.sochen.dto.response.SystemModuleDTO;
import com.sochen.dto.response.WeeklyDeliveryDayDTO;
import com.sochen.exception.BadRequestException;
import com.sochen.exception.NotFoundException;
import com.sochen.domain.Creator;
import com.sochen.domain.User;
import com.sochen.domain.enums.UserRole;
import com.sochen.dto.response.AdminUserItemDTO;
import com.sochen.repository.ContentHeartbeatRepository;
import com.sochen.repository.ContentRepository;
import com.sochen.repository.CreatorEarningRepository;
import com.sochen.repository.CreatorRepository;
import com.sochen.repository.DistributionRegionRepository;
import com.sochen.repository.ManagedUserViewRepository;
import com.sochen.repository.MonthlyMetricRepository;
import com.sochen.repository.OfflineContentRepository;
import com.sochen.repository.PendingContentRepository;
import com.sochen.repository.SubscriptionRepository;
import com.sochen.repository.SystemModuleRepository;
import com.sochen.repository.UserLikeRepository;
import com.sochen.repository.UserRepository;
import com.sochen.repository.PaymentRepository;
import com.sochen.repository.WeeklyDeliveryRepository;
import com.sochen.util.DisplayFormatter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class AdminService {

    private final PendingContentRepository pendingRepo;
    private final DistributionRegionRepository regionRepo;
    private final SystemModuleRepository systemRepo;
    private final WeeklyDeliveryRepository weeklyRepo;
    private final MonthlyMetricRepository metricRepo;
    private final ManagedUserViewRepository managedUserRepo;
    private final UserRepository userRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final ContentRepository contentRepository;
    private final CreatorRepository creatorRepository;
    private final UserLikeRepository userLikeRepository;
    private final OfflineContentRepository offlineContentRepository;
    private final ContentHeartbeatRepository heartbeatRepository;
    private final CreatorEarningRepository earningRepository;
    private final PaymentRepository paymentRepository;

    public AdminService(PendingContentRepository pendingRepo,
                        DistributionRegionRepository regionRepo,
                        SystemModuleRepository systemRepo,
                        WeeklyDeliveryRepository weeklyRepo,
                        MonthlyMetricRepository metricRepo,
                        ManagedUserViewRepository managedUserRepo,
                        UserRepository userRepository,
                        SubscriptionRepository subscriptionRepository,
                        ContentRepository contentRepository,
                        CreatorRepository creatorRepository,
                        UserLikeRepository userLikeRepository,
                        OfflineContentRepository offlineContentRepository,
                        ContentHeartbeatRepository heartbeatRepository,
                        CreatorEarningRepository earningRepository,
                        PaymentRepository paymentRepository) {
        this.pendingRepo = pendingRepo;
        this.regionRepo = regionRepo;
        this.systemRepo = systemRepo;
        this.weeklyRepo = weeklyRepo;
        this.metricRepo = metricRepo;
        this.managedUserRepo = managedUserRepo;
        this.userRepository = userRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.contentRepository = contentRepository;
        this.creatorRepository = creatorRepository;
        this.userLikeRepository = userLikeRepository;
        this.offlineContentRepository = offlineContentRepository;
        this.heartbeatRepository = heartbeatRepository;
        this.earningRepository = earningRepository;
        this.paymentRepository = paymentRepository;
    }

    @Transactional(readOnly = true)
    public List<PendingContentDTO> listPending() {
        return pendingRepo.findAllByStatusOrderByUploadDateDesc("PENDING").stream()
                .map(this::toPendingDto)
                .toList();
    }

    @Transactional
    public void approve(Long id) {
        PendingContent pending = pendingRepo.findById(id)
                .orElseThrow(() -> new NotFoundException("Bekleyen içerik bulunamadı"));

        if ("APPROVED".equals(pending.getStatus())) {
            return;
        }
        pending.setStatus("APPROVED");

        com.sochen.domain.Content content = com.sochen.domain.Content.builder()
                .title(pending.getTitle())
                .category(pending.getCategory())
                .topic(pending.getTopic() != null && !pending.getTopic().isBlank()
                        ? pending.getTopic() : "general")
                .thumbnail(pending.getThumbnail())
                .duration(pending.getDuration() != null && !pending.getDuration().isBlank()
                        ? pending.getDuration() : "—")
                .subscriberOnly(pending.isSubscriberOnly())
                .uploadDate(pending.getUploadDate())
                .views(0L)
                .creator(pending.getCreator())
                .creatorId(pending.getCreatorId())
                .description(pending.getDescription() != null ? pending.getDescription() : "")
                .mediaUrl(pending.getMediaUrl())
                .simulationLikes(0L)
                .build();
        contentRepository.save(content);

        creatorRepository.findById(pending.getCreatorId()).ifPresent(creator -> {
            creator.setTotalContent(creator.getTotalContent() + 1);
            creatorRepository.save(creator);
        });
    }

    @Transactional
    public void reject(Long id, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new BadRequestException("Reddetme sebebi belirtilmelidir");
        }
        PendingContent pending = pendingRepo.findById(id)
                .orElseThrow(() -> new NotFoundException("Bekleyen içerik bulunamadı"));
        pending.setStatus("REJECTED");
        pending.setRejectionReason(reason);
    }

    @Transactional(readOnly = true)
    public AdminStatsDTO getStats() {
        YearMonth now = YearMonth.now();
        OffsetDateTime monthStart = now.atDay(1).atStartOfDay().atOffset(java.time.ZoneOffset.UTC);
        OffsetDateTime monthEnd = now.plusMonths(1).atDay(1).atStartOfDay().atOffset(java.time.ZoneOffset.UTC);

        // Cash-basis: revenue = sum of actual payments this calendar month
        List<com.sochen.domain.Payment> monthPayments = paymentRepository.findAllBySuccessTrue().stream()
                .filter(p -> !p.getCreatedAt().isBefore(monthStart) && p.getCreatedAt().isBefore(monthEnd))
                .toList();
        BigDecimal monthlyRevenue = monthPayments.stream()
                .map(com.sochen.domain.Payment::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // If no payment records (e.g., admin-granted subs), fall back to active sub prices this month
        if (monthlyRevenue.compareTo(BigDecimal.ZERO) == 0) {
            List<Subscription> activeSubs = subscriptionRepository.findAllByActive(true);
            monthlyRevenue = activeSubs.stream()
                    .map(Subscription::getPrice)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        long activeSubscribers = subscriptionRepository.countByActive(true);
        long publishedContent = contentRepository.count();
        long pendingApprovals = pendingRepo.countByStatus("PENDING");
        long totalUsers = userRepository.countByRoleNot(UserRole.ADMIN);

        // Churn rate: inactive / total subscription records
        long totalSubscriptions = subscriptionRepository.count();
        long inactiveSubscriptions = totalSubscriptions - activeSubscribers;
        String churnRate;
        if (totalSubscriptions == 0) {
            churnRate = "—";
        } else if (inactiveSubscriptions == 0) {
            churnRate = "%0,0";
        } else {
            long pct = inactiveSubscriptions * 100 / totalSubscriptions;
            churnRate = "%" + pct + ",0";
        }

        BigDecimal arpu = activeSubscribers > 0
                ? monthlyRevenue.divide(BigDecimal.valueOf(activeSubscribers), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        return new AdminStatsDTO(
                DisplayFormatter.formatCurrencyDecimal(monthlyRevenue),
                "—",
                DisplayFormatter.formatThousands(activeSubscribers),
                "—",
                DisplayFormatter.formatThousands(publishedContent),
                pendingApprovals > 0 ? "+" + pendingApprovals + " beklemede" : "—",
                DisplayFormatter.formatThousands(totalUsers),
                "—",
                churnRate,
                "—",
                DisplayFormatter.formatCurrencyDecimal(arpu),
                "—"
        );
    }

    @Transactional(readOnly = true)
    public List<FinancialDataPointDTO> getFinancialSeries() {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MMM yyyy", new Locale("tr", "TR"));
        YearMonth now = YearMonth.now();
        int activeSubscribers = (int) subscriptionRepository.countByActive(true);

        List<com.sochen.domain.Payment> allPayments = paymentRepository.findAllBySuccessTrue();

        if (!allPayments.isEmpty()) {
            // Cash-basis from payment history
            java.util.Map<YearMonth, BigDecimal> revenueByMonth = new java.util.HashMap<>();
            YearMonth earliest = now;
            for (com.sochen.domain.Payment p : allPayments) {
                YearMonth ym = YearMonth.from(p.getCreatedAt());
                revenueByMonth.merge(ym, p.getAmount(), BigDecimal::add);
                if (ym.isBefore(earliest)) earliest = ym;
            }
            List<FinancialDataPointDTO> result = new ArrayList<>();
            YearMonth cursor = earliest;
            while (!cursor.isAfter(now)) {
                BigDecimal rev = revenueByMonth.getOrDefault(cursor, BigDecimal.ZERO);
                result.add(new FinancialDataPointDTO(cursor.atDay(1).format(fmt), rev, activeSubscribers));
                cursor = cursor.plusMonths(1);
            }
            return result;
        }

        // Fallback: derive purchase month from nextBillingDate when no payment records exist
        List<Subscription> activeSubs = subscriptionRepository.findAllByActive(true);
        java.util.Map<YearMonth, BigDecimal> revenueByMonth = new java.util.HashMap<>();
        for (Subscription sub : activeSubs) {
            LocalDate purchaseDate = "yearly".equalsIgnoreCase(sub.getPlanId())
                    ? sub.getNextBillingDate().minusYears(1)
                    : sub.getNextBillingDate().minusMonths(1);
            YearMonth ym = YearMonth.from(purchaseDate);
            revenueByMonth.merge(ym, sub.getPrice(), BigDecimal::add);
        }

        if (revenueByMonth.isEmpty()) {
            List<FinancialDataPointDTO> result = new ArrayList<>();
            for (int i = 2; i >= 0; i--) {
                result.add(new FinancialDataPointDTO(now.minusMonths(i).atDay(1).format(fmt), BigDecimal.ZERO, 0));
            }
            return result;
        }

        YearMonth earliest = revenueByMonth.keySet().stream().min(java.util.Comparator.naturalOrder()).orElse(now);
        List<FinancialDataPointDTO> result = new ArrayList<>();
        YearMonth cursor = earliest;
        while (!cursor.isAfter(now)) {
            BigDecimal rev = revenueByMonth.getOrDefault(cursor, BigDecimal.ZERO);
            result.add(new FinancialDataPointDTO(cursor.atDay(1).format(fmt), rev, activeSubscribers));
            cursor = cursor.plusMonths(1);
        }
        return result;
    }

    @Transactional(readOnly = true)
    public List<RevenueDataPointDTO> getRevenueSeries() {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MMM yyyy", new Locale("tr", "TR"));
        YearMonth now = YearMonth.now();

        List<com.sochen.domain.Payment> allPayments = paymentRepository.findAllBySuccessTrue();

        if (!allPayments.isEmpty()) {
            java.util.Map<YearMonth, BigDecimal> revenueByMonth = new java.util.HashMap<>();
            YearMonth earliest = now;
            for (com.sochen.domain.Payment p : allPayments) {
                YearMonth ym = YearMonth.from(p.getCreatedAt());
                revenueByMonth.merge(ym, p.getAmount(), BigDecimal::add);
                if (ym.isBefore(earliest)) earliest = ym;
            }
            List<RevenueDataPointDTO> result = new ArrayList<>();
            YearMonth cursor = earliest;
            while (!cursor.isAfter(now)) {
                BigDecimal rev = revenueByMonth.getOrDefault(cursor, BigDecimal.ZERO);
                result.add(new RevenueDataPointDTO(cursor.atDay(1).format(fmt), rev));
                cursor = cursor.plusMonths(1);
            }
            return result;
        }

        // Fallback: derive from subscriptions
        List<Subscription> activeSubs = subscriptionRepository.findAllByActive(true);
        java.util.Map<YearMonth, BigDecimal> revenueByMonth = new java.util.HashMap<>();
        for (Subscription sub : activeSubs) {
            LocalDate purchaseDate = "yearly".equalsIgnoreCase(sub.getPlanId())
                    ? sub.getNextBillingDate().minusYears(1)
                    : sub.getNextBillingDate().minusMonths(1);
            YearMonth ym = YearMonth.from(purchaseDate);
            revenueByMonth.merge(ym, sub.getPrice(), BigDecimal::add);
        }

        if (revenueByMonth.isEmpty()) {
            List<RevenueDataPointDTO> result = new ArrayList<>();
            for (int i = 2; i >= 0; i--) {
                result.add(new RevenueDataPointDTO(now.minusMonths(i).atDay(1).format(fmt), BigDecimal.ZERO));
            }
            return result;
        }

        YearMonth earliest = revenueByMonth.keySet().stream().min(java.util.Comparator.naturalOrder()).orElse(now);
        List<RevenueDataPointDTO> result = new ArrayList<>();
        YearMonth cursor = earliest;
        while (!cursor.isAfter(now)) {
            BigDecimal rev = revenueByMonth.getOrDefault(cursor, BigDecimal.ZERO);
            result.add(new RevenueDataPointDTO(cursor.atDay(1).format(fmt), rev));
            cursor = cursor.plusMonths(1);
        }
        return result;
    }

    @Transactional(readOnly = true)
    public List<ManagedUserDTO> listManagedUsers(String context) {
        java.util.Map<Long, Subscription> subMap = subscriptionRepository.findAll().stream()
                .collect(java.util.stream.Collectors.toMap(Subscription::getUserId, s -> s,
                        (a, b) -> a));

        // Cash-basis: this month's payment per user
        YearMonth now = YearMonth.now();
        OffsetDateTime monthStart = now.atDay(1).atStartOfDay().atOffset(java.time.ZoneOffset.UTC);
        OffsetDateTime monthEnd = now.plusMonths(1).atDay(1).atStartOfDay().atOffset(java.time.ZoneOffset.UTC);

        java.util.Map<Long, BigDecimal> thisMonthPayments = paymentRepository.findAllBySuccessTrue().stream()
                .filter(p -> !p.getCreatedAt().isBefore(monthStart) && p.getCreatedAt().isBefore(monthEnd))
                .collect(java.util.stream.Collectors.groupingBy(
                        com.sochen.domain.Payment::getUserId,
                        java.util.stream.Collectors.reducing(BigDecimal.ZERO,
                                com.sochen.domain.Payment::getAmount, BigDecimal::add)));

        return userRepository.findAll().stream()
                .filter(u -> u.getRole() != UserRole.ADMIN)
                .sorted(java.util.Comparator.comparing(User::getName))
                .map(u -> {
                    Subscription sub = subMap.get(u.getId());
                    boolean active = sub != null && sub.isActive();
                    String tier = active ? sub.getPlanName() : "Ücretsiz";
                    String status = active ? "Aktif" : "Ücretsiz";
                    // Cash-basis monthly revenue: actual payment this month, or fallback for monthly subs
                    BigDecimal mrr = thisMonthPayments.getOrDefault(u.getId(), BigDecimal.ZERO);
                    if (mrr.compareTo(BigDecimal.ZERO) == 0 && active) {
                        // No payment record this month — for monthly subscribers still show their price
                        // (they continuously pay each month); yearly shows 0 after purchase month
                        if ("monthly".equalsIgnoreCase(sub.getPlanId())) {
                            mrr = sub.getPrice();
                        }
                    }
                    return new ManagedUserDTO(u.getId(), u.getName(), u.getEmail(), tier, status, mrr);
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SystemModuleDTO> listSystemModules() {
        return systemRepo.findAllByOrderBySortOrderAsc().stream()
                .map(this::toSystemModuleDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<DistributionRegionDTO> listDistributionRegions() {
        return regionRepo.findAllByOrderByIdAsc().stream()
                .map(this::toRegionDto)
                .toList();
    }

    public DistributionStatsDTO getDistributionStats() {
        return new DistributionStatsDTO(
                47,
                7,
                DisplayFormatter.formatThousands(12_450),
                234,
                "%97.2"
        );
    }

    @Transactional(readOnly = true)
    public List<WeeklyDeliveryDayDTO> listWeeklyDeliveries() {
        return weeklyRepo.findAllByOrderByDayOfWeekAsc().stream()
                .map(d -> new WeeklyDeliveryDayDTO(d.getDayLabel(), d.getDeliveryCount()))
                .toList();
    }

    private PendingContentDTO toPendingDto(PendingContent p) {
        return new PendingContentDTO(
                p.getId(),
                p.getTitle(),
                p.getCreator(),
                p.getCategory().getModerationLabel(),
                DisplayFormatter.formatDisplayDate(p.getUploadDate()),
                p.getThumbnail(),
                p.getMediaUrl(),
                p.getCategory().toJson(),
                p.isSubscriberOnly()
        );
    }

    private SystemModuleDTO toSystemModuleDto(SystemModule m) {
        return new SystemModuleDTO(
                m.getName(),
                m.getStatus(),
                DisplayFormatter.formatPercentage(m.getUptimePercent()),
                DisplayFormatter.formatAbbreviatedCount(m.getRequestCount())
        );
    }

    private DistributionRegionDTO toRegionDto(DistributionRegion r) {
        return new DistributionRegionDTO(
                r.getId(),
                r.getRegion(),
                r.getDistributionPoints(),
                r.getMonthlyAmount(),
                DisplayFormatter.formatDisplayDate(r.getLastDelivery()),
                r.getStatus()
        );
    }

    // ── Phase 4: Geliştirici Araçları ────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<AdminUserItemDTO> listAllUsers() {
        Set<Long> subscribedIds = subscriptionRepository.findAll().stream()
                .filter(com.sochen.domain.Subscription::isActive)
                .map(com.sochen.domain.Subscription::getUserId)
                .collect(java.util.stream.Collectors.toSet());
        return userRepository.findAll().stream()
                .map(u -> new AdminUserItemDTO(
                        u.getId(),
                        u.getName(),
                        u.getEmail(),
                        u.getRole().name(),
                        subscribedIds.contains(u.getId())))
                .toList();
    }

    @Transactional
    public void changeUserRole(Long userId, String role) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("Kullanıcı bulunamadı"));
        UserRole newRole;
        try {
            newRole = UserRole.valueOf(role.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Geçersiz rol: " + role);
        }
        user.setRole(newRole);
        if (newRole == UserRole.CREATOR && !creatorRepository.existsById(userId)) {
            creatorRepository.save(Creator.builder()
                    .id(userId)
                    .name(user.getName())
                    .avatar(DisplayFormatter.avatarInitials(user.getName()))
                    .type("Bağımsız İçerik Üreticisi")
                    .bio("")
                    .followers(0L)
                    .totalContent(0)
                    .totalViews(0L)
                    .build());
        }
    }

    @Transactional
    public void grantSubscription(Long userId, String planId, int months) {
        userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("Kullanıcı bulunamadı"));
        String planName;
        BigDecimal price;
        if ("yearly".equalsIgnoreCase(planId)) {
            planName = "Yıllık Premium";
            price = new BigDecimal("999.00");
        } else {
            planName = "Aylık Premium";
            price = new BigDecimal("99.00");
        }
        java.util.Optional<com.sochen.domain.Subscription> existing = subscriptionRepository.findByUserId(userId);
        LocalDate nextBilling = LocalDate.now().plusMonths(months);
        if (existing.isPresent()) {
            com.sochen.domain.Subscription sub = existing.get();
            sub.setPlanId(planId);
            sub.setPlanName(planName);
            sub.setPrice(price);
            sub.setActive(true);
            sub.setNextBillingDate(nextBilling);
        } else {
            subscriptionRepository.save(com.sochen.domain.Subscription.builder()
                    .userId(userId)
                    .planId(planId)
                    .planName(planName)
                    .price(price)
                    .active(true)
                    .nextBillingDate(nextBilling)
                    .build());
        }
    }

    @Transactional
    public void simulateTraffic(Long contentId, long views, long likes) {
        contentRepository.findById(contentId)
                .orElseThrow(() -> new NotFoundException("İçerik bulunamadı"));
        contentRepository.addSimulatedTraffic(contentId, views, likes);
    }

    @Transactional
    public void deleteUser(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("Kullanıcı bulunamadı"));
        if (user.getRole() == UserRole.ADMIN) {
            throw new BadRequestException("Admin kullanıcılar silinemez");
        }
        creatorRepository.findById(userId).ifPresent(creatorRepository::delete);
        subscriptionRepository.findByUserId(userId).ifPresent(subscriptionRepository::delete);
        userRepository.deleteById(userId);
    }

    @Transactional
    public void deleteContent(Long contentId) {
        if (!contentRepository.existsById(contentId)) {
            throw new NotFoundException("İçerik bulunamadı");
        }
        userLikeRepository.deleteAllByContentId(contentId);
        offlineContentRepository.deleteAllByContentId(contentId);
        earningRepository.deleteAllByContentId(contentId);
        heartbeatRepository.deleteAllByContentId(contentId);
        contentRepository.deleteById(contentId);
    }
}
