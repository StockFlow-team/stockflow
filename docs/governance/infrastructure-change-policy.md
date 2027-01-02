# Infrastructure change policy

## Ownership and access

Each environment has its own account, credentials, state bucket and state. The provider, the backend
and every script accept only the account of the environment. Production also needs the
[Production approval process](production-approval-policy.md), even to read it.

Keep credentials, state, plans and backend files out of Git. Never print a secret. Keep the provider
locks in Git, and the same in both environments.

## Every change

1. Change the code in a branch and pass the [offline checks](../runbooks/terraform-operations.md#check-a-change-without-aws).
2. Merge it into `develop` through a pull request.
3. Save a plan, and run `plan_guard.py` on it.
4. Read the summary. Each change must come from the reviewed code. Stop if something else appears.
5. Apply that saved plan. Any other change needs a new plan.
6. Run the smoke test.

The guard fails if the plan would delete, replace or forget a database, a secret, a bucket, a repository,
the server or its disk. Nobody may avoid it with `-target`, by removing a protection or by editing the state. To really
remove one of them, the team first agrees on it and on its backup, in a pull request of its own.

After a failed apply, follow [the runbook](../runbooks/qa-deployment.md#after-a-partial-apply). Never repair it by
hand in the console, because the next plan would undo or duplicate the repair.

## Separate decisions

The Terraform workflow runs without credentials and authorizes nothing. Passing the quality gates,
publishing an image, deploying to QA and promoting to Production are four different decisions.
