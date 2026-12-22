# Diabetes Calculator – arc42

Minimal architecture documentation, focused on business rules.

1. [Introduction and Goals](arc42/01-introduction-and-goals.md)
2. [Constraints](arc42/02-constraints.md)
3. [Context and Scope](arc42/03-context-and-scope.md)
4. [Solution Strategy](arc42/04-solution-strategy.md)
5. [Building Block View](arc42/05-building-block-view.md)
6. [Runtime View](arc42/06-runtime-view.md)
7. [Deployment View](arc42/07-deployment-view.md)
8. [Crosscutting Concepts – Business Rules](arc42/08-crosscutting-concepts.md)
9. [Architecture Decisions](arc42/09-architecture-decisions.md)
10. [Quality Requirements](arc42/10-quality-requirements.md)
11. [Risks and Technical Debt](arc42/11-risks-and-technical-debt.md)
12. [Glossary](arc42/12-glossary.md)

Meal photo and food lookup (text) AI model benchmarks: [benchmark-reports](benchmark-reports/) (one dated report per run; `script/benchmark/run_photo_benchmark.cmd` and `run_food_lookup_benchmark.cmd`). Real meal photos for future benchmarks are collected on the server when `AI_CAPTURE_DIR` is set ([§8.11](arc42/08-crosscutting-concepts.md#811-meal-photo-estimation-ai), "Benchmark data").

Weekly and monthly AI reports – rules, prompt inputs, known gaps and improvement ideas (Polish): [raporty.md](raporty.md).
