
package com.codingshuttle.projects.lovable_clone.service.Impl;

import com.codingshuttle.projects.lovable_clone.dto.subscription.SubscriptionResponse;
import com.codingshuttle.projects.lovable_clone.entity.Plan;
import com.codingshuttle.projects.lovable_clone.entity.Subscription;
import com.codingshuttle.projects.lovable_clone.entity.User;
import com.codingshuttle.projects.lovable_clone.enums.ProjectRole;
import com.codingshuttle.projects.lovable_clone.enums.SubscriptionStatus;
import com.codingshuttle.projects.lovable_clone.error.ResourceNotFoundException;
import com.codingshuttle.projects.lovable_clone.mapper.SubscriptionMapper;
import com.codingshuttle.projects.lovable_clone.repository.PlanRepository;
import com.codingshuttle.projects.lovable_clone.repository.ProjectMemberRepository;
import com.codingshuttle.projects.lovable_clone.repository.SubscriptionRepository;
import com.codingshuttle.projects.lovable_clone.repository.UserRepository;
import com.codingshuttle.projects.lovable_clone.security.AuthUtils;
import com.codingshuttle.projects.lovable_clone.service.SubscriptionService;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Set;

import static com.codingshuttle.projects.lovable_clone.enums.SubscriptionStatus.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class SubscriptionServiceImpl implements SubscriptionService
{
    private final AuthUtils utils;
    private final SubscriptionRepository subscriptionRepository;
    private final SubscriptionMapper subscriptionMapper;
    private final UserRepository userRepository;
    private final PlanRepository planRepository;
    private final ProjectMemberRepository projectMemberRepository;

    private static final Integer FREE_TIER_PROJECTS_ALLOWED = 100;

    @Override
    public SubscriptionResponse getCurrentSubscription()
    {
        Long userId = utils.getCurrentUserId();

        var currentSubscription = subscriptionRepository
                .findByUser_IdAndStatusIn(
                        userId,
                        Set.of(ACTIVE, PAST_DUE, TRIALING)
                )
                .orElse(new Subscription());

        return subscriptionMapper.toSubscriptionResponse(currentSubscription);
    }

    @Override
    @Transactional
    public void activateSubscription(
            Long userId,
            Long planId,
            String subscriptionId,
            String customerId
    )
    {
        boolean exists = subscriptionRepository
                .existsByStripeSubscriptionId(subscriptionId);

        if (exists) return;

        User user = getUser(userId);
        Plan plan = getPlan(planId);

        Subscription subscription = Subscription.builder()
                .user(user)
                .plan(plan)
                .stripeCustomerId(customerId)
                .stripeSubscriptionId(subscriptionId)
                .status(INCOMPLETE)
                .build();

        subscriptionRepository.save(subscription);
    }

    @Override
    @Transactional
    public void updateSubscription(
            String gatewaySubscriptionId,
            SubscriptionStatus status,
            Instant periodStart,
            Instant periodEnd,
            Boolean cancelAtPeriodEnd,
            Long planId
    )
    {
        Subscription subscription = getSubscription(gatewaySubscriptionId);

        boolean hasSubscriptionUpdated = false;

        if (status != null && status != subscription.getStatus())
        {
            subscription.setStatus(status);
            hasSubscriptionUpdated = true;
        }

        if (periodStart != null && !periodStart.equals(subscription.getCurrentPeriodStart()))
        {
            subscription.setCurrentPeriodStart(periodStart);
            hasSubscriptionUpdated = true;
        }

        if (periodEnd != null && !periodEnd.equals(subscription.getCurrentPeriodEnd()))
        {
            subscription.setCurrentPeriodEnd(periodEnd);
            hasSubscriptionUpdated = true;
        }

        if (cancelAtPeriodEnd != null && !cancelAtPeriodEnd.equals(subscription.getCancelAtPeriodEnd()))
        {
            subscription.setCancelAtPeriodEnd(cancelAtPeriodEnd);
            hasSubscriptionUpdated = true;
        }

        if (planId != null &&
                (subscription.getPlan() == null ||
                        !planId.equals(subscription.getPlan().getId())))
        {
            Plan newPlan = getPlan(planId);
            subscription.setPlan(newPlan);
            hasSubscriptionUpdated = true;
        }

        if (hasSubscriptionUpdated)
        {
            log.debug("Subscription has been updated: {}", gatewaySubscriptionId);
            subscriptionRepository.save(subscription);
        }
    }

    @Override
    @Transactional
    public void cancelSubscription(String gatewaySubscriptionId)
    {
        Subscription subscription = getSubscription(gatewaySubscriptionId);

        if (subscription.getStatus() == CANCELED)
        {
            log.debug("Subscription is already canceled, gatewaySubscriptionId: {}", gatewaySubscriptionId);
            return;
        }

        subscription.setStatus(CANCELED);
        subscription.setCancelAtPeriodEnd(false);
        subscriptionRepository.save(subscription);
    }

    @Override
    @Transactional
    public void renewSubscriptionPeriod(
            String gatewaySubscriptionId,
            Instant periodStart,
            Instant periodEnd
    )
    {
        Subscription subscription = getSubscription(gatewaySubscriptionId);

        Instant newStart = periodStart != null
                ? periodStart
                : subscription.getCurrentPeriodEnd();

        subscription.setCurrentPeriodStart(newStart);
        subscription.setCurrentPeriodEnd(periodEnd);

        if (subscription.getStatus() == SubscriptionStatus.PAST_DUE ||
                subscription.getStatus() == SubscriptionStatus.INCOMPLETE)
        {
            subscription.setStatus(SubscriptionStatus.ACTIVE);
        }

        subscriptionRepository.save(subscription);
    }

    @Override
    @Transactional
    public void markSubscriptionPastDue(String gatewaySubscriptionId)
    {
        Subscription subscription = getSubscription(gatewaySubscriptionId);

        if (subscription.getStatus() == SubscriptionStatus.PAST_DUE)
        {
            log.debug("Subscription is already past due, gatewaySubscriptionId: {}", gatewaySubscriptionId);
            return;
        }

        subscription.setStatus(SubscriptionStatus.PAST_DUE);
        subscriptionRepository.save(subscription);

        // Notify user via email.
    }

    @Override
    public boolean canCreateNewProject()
    {
        Long userId = utils.getCurrentUserId();

        SubscriptionResponse currentSubscription = getCurrentSubscription();

        long countOfOwnedProjects =
                projectMemberRepository.countProjectsOwnedByUser(
                        userId,
                        ProjectRole.OWNER
                );

        if (currentSubscription.plan() == null)
        {
            return countOfOwnedProjects < FREE_TIER_PROJECTS_ALLOWED;
        }

        return countOfOwnedProjects < currentSubscription.plan().maxProjects();
    }

    // Utility Methods

    private User getUser(Long userId)
    {
        return userRepository.findById(userId)
                .orElseThrow(() ->
                        new ResourceNotFoundException("User", userId.toString()));
    }

    private Plan getPlan(Long planId)
    {
        return planRepository.findById(planId)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Plan", planId.toString()));
    }

    private Subscription getSubscription(String gatewaySubscriptionId)
    {
        return subscriptionRepository.findByStripeSubscriptionId(gatewaySubscriptionId)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Subscription", gatewaySubscriptionId));
    }
}
