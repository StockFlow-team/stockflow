# StockFlow - Infrastructure as Code

One Terraform definition for the AWS accounts of QA and Production.

| Path | Content |
| --- | --- |
| `environments/qa`, `environments/production` | The root of each account: its settings, backend example and tests |
| `modules/platform` | The complete platform. Its [service map](modules/platform/services.tf) defines the eight services |
| `modules/networking`, `modules/security`, `modules/compute` | The network and the server, which Production already had |
| `../scripts/deploy` | Python scripts to prepare an account, publish, check a plan, pause and test |

Start with the document that you need:

- [Deploy StockFlow to AWS QA](../../docs/runbooks/qa-deployment.md): every command, in order, and the cost.
- [AWS infrastructure](../../docs/architecture/terraform-infrastructure.md): what exists and why.
- [Terraform operations](../../docs/runbooks/terraform-operations.md): offline checks, a new service, the state and Production.
- [Infrastructure change policy](../../docs/governance/infrastructure-change-policy.md).

## Rules

- Use the Terraform version of [.terraform-version](.terraform-version) and the committed provider locks.
- Never commit credentials, a state, a plan, `backend.hcl` or `*.tfvars` files. Git ignores them.
- The account ID of an environment is only in its `settings.json` and its `backend.hcl.example`.
- Run `plan_guard.py` on every plan, and apply only that saved plan.
