package com.finwatch.savings.application;

import com.finwatch.savings.domain.SavingsGoal;
import com.finwatch.savings.domain.SavingsProgress;

public record SavingsGoalView(SavingsGoal goal, String fundingAccountName, SavingsProgress progress) {
}
