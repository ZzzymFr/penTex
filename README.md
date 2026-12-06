# penTex

penTex is a Java 17 Swing desktop app for doing math by hand. You write on a zoomable ink canvas. When a formula ends in `=`, a neural network bundled with the app reads the handwriting as LaTeX and offers to calculate it, graph it, draw a phase portrait (for a differential equation) or save it. The answer is typeset next to your ink. Calculations and graphs collect in a History panel and can be laid out on A4 pages and exported as a PDF.

The project was called **Math Lab** until commit `26ab3f7`. The window title, the license header and the data folder (`~/.mathlab`) still use that name.

---

## Team Information

CSC207H1F, Fall 2026, Group 27.

### Team Members

| Member | Git author names in this repository |
|---|---|
| Yuanmo (Frank) Zha | `Frank`, `Frankie`, `Frank Zha`, `Ymo Zag` (GitHub `ZzzymFr`) |
| Haoxiang Zhao | `Haoxiang Zhao`, `Mjff778` |
| Haoyu Wang | `RAY`, `Mengwanzhouoffical` |
| Bojun (Eric) Yang | `Eric-Yang-33213`, `Phantom` |

The four names are the signatures in [TeamContract.md](TeamContract.md). `Frank`/`Frankie`/`Ymo Zag` and `Eric-Yang-33213`/`Phantom` share author addresses. [AGENTS.md](AGENTS.md) states that `RAY` and `Mengwanzhouoffical` are the same person, and that person's first graph commit (`662ba4b`) was merged from the `haoyuwang` branch.

---

## Project Description

### Domain

**Education / math productivity.**

A student writes math the way they would on paper. penTex groups the strokes into formulas and reads each one when the writer pauses. Once a formula ends in `=`, or is a finished comparison such as `2x>5`, a popup shows the recognized LaTeX with the actions that apply:

- **Calculate**: arithmetic, equations and inequalities in one unknown, sets, vectors, user-defined functions, derivatives, limits, sums and products, and logical quantifiers. All of it is evaluated by the app's own math engine. Integrals are the one exception: the antiderivative comes from the Newton web API.
- **Graph**: `y = f(x)` curves, `z = f(x, y)` surfaces, and implicit equations in `x, y` or `x, y, z`. Graphs are drawn as interactive Java2D cards on the canvas.
- **Phase Portrait**: slope fields for first-order ODEs, and phase planes for second-order equations and two-equation systems.
- **Recognize**: save the formula to History without calculating it.

Everything the user explicitly calculates or graphs is recorded in **History**, stored on disk. From there it can go into **PDF Studio**, a page editor with text, tables, figures and columns. Pages export to PDF through Apache PDFBox. Canvases can be saved and reopened.

---

## User Stories

There is one story per team member. Each is credited to the member whose commits implement it (see [MVP](#minimal-viable-product-mvp)).

### User Story 1: handwriting recognition (Yuanmo Zha)
As a student, I want to write a formula by hand and have the app read it as LaTeX, so that I never have to type LaTeX myself.

### User Story 2: calculation (Haoxiang Zhao)
As a student, I want to write an `=` after an expression or an equation and see the answer written next to it, so that I can check my work without leaving the page.

### User Story 3: graphs and phase portraits (Haoyu Wang)
As a student, I want to graph a function, surface or differential equation I have written and then pan, zoom and trace it, so that I can see how it behaves.

### User Story 4: history, documents and saved canvases (Bojun Yang)
As a student, I want my calculations and graphs collected automatically, arranged into a document I can export as a PDF, and my canvas saved for later, so that my work survives the session and can be shared.

---

## Use Cases

Each use case follows the lecture format: an actor, a main flow and alternative flows. "The user" is the person writing on the canvas.

### Use Case 1: Recognize a handwritten formula
**Actor:** user. **Lead:** Yuanmo Zha.

**Main flow**
1. The user writes a formula with the pen tool and ends it with `=`.
2. After a 500 ms pause (`AnswerCanvasPage.POPUP_DELAY_MILLIS`), the canvas renders that formula's strokes into a gray-on-white image at a fixed scale (`CanvasFormulaReader`, `FormulaImageRenderer`). This happens on the Swing thread, and the result is a `FormulaCapture`.
3. Recognition runs on a background worker thread (`AnswerWorker`). `VitalMiniFormulaRecognizer` resizes and pads the image the same way training did (`FormulaImagePreprocessor`, `CropScale`). Then `vital_mini.generate` runs a beam search of width 3 over the TorchScript model and returns LaTeX.
4. A popup shows the typeset LaTeX with the buttons that apply to it: **Calculate**, **Graph**, **Phase Portrait**, **Recognize**.

**Alternative flows**
- *No `=` and not a finished comparison:* no popup opens (`PopupGate`). If the LaTeX could be calculated, a faint `=` chip is offered instead (`FaintOffer`).
- *The model drops the trailing `=`:* `CaptureReader` reads the formula again without the `=` ink and adds the `=` back.
- *Recognition fails or returns nothing:* an error card reads "Can't read formula / Try writing it a bit clearer".
- *The ink changes while being read:* the result is discarded (`SharedCanvas.isCurrent`).
- *The user lassoes existing ink:* the popup opens without an `=` and shows all four buttons, greying out the ones that don't apply.

### Use Case 2: Calculate a formula
**Actor:** user. **Lead:** Haoxiang Zhao.

**Main flow**
1. The user clicks **Calculate** in the popup. The LaTeX from Use Case 1 is reused, so the formula is not read again.
2. `EvaluateController` passes the LaTeX to `IntegralRouter`, which sends non-integrals to `EvaluateInteractor`.
3. The interactor tokenizes the LaTeX (`MathLexer`), parses it into an expression tree (`MathParser`) and picks a route:
   - no unknowns: evaluate, once per `\pm` sign choice (at most 4 `\pm` signs)
   - one unknown in an equation or inequality: solutions, intervals or excluded values (`ConditionAnswerer`)
   - a derivative with no value given for the variable: the symbolic derivative
   - `f(x)=…`: store the definition for later formulas (`FunctionDefiner`)
4. `EvaluatePresenter` formats the result into `MathLabViewModel`, which fires a property change.
5. The canvas typesets the answer beside the `=`. The formula and result are sent to PDF Studio's library and recorded in History.

**Alternative flows**
- *Syntax problem* (empty input, nothing on one side of `=`, several `=`, an unknown variable, more than one unknown): an "invalid" error card with a short reason (`InvalidOutputData`).
- *Uncalculable* (result too large, work budget exceeded, more than 4 `\pm`, nesting too deep): an error card with a plain reason (`UncalculableOutputData`). The formula is still sent to History without an answer.
- *A definition:* a "defined" notice is shown and no answer is drawn.

### Use Case 2a: Calculate an integral
**Actor:** user. **Lead:** Haoyu Wang.

**Main flow**
1. The user clicks **Calculate** on a formula containing `\int`.
2. `IntegralRouter` sends it to `IntegrateInteractor`, which parses the integrand, variable and bounds (`IntegralParser`).
3. For a definite integral, the bounds are checked to be finite numbers before any network call.
4. `NewtonAntiderivativeGateway` sends `GET https://newton.vercel.app/api/v2/integrate/<expression>` and turns the result into LaTeX (`NewtonResultReader`).
5. For a definite integral, `F(b) − F(a)` is evaluated locally (`DefiniteIntegral`). `IntegratePresenter` publishes the answer to the same view model as Use Case 2.

**Alternative flows**
- *Network error or timeout* (5 s connect, 15 s total): `OFFLINE`.
- *Non-200 status, or a result containing `NaN`, `undefined` or `Infinity`:* `NO_ANSWER`.
- *An infinite bound:* `IMPROPER`. *Undefined when evaluated:* `UNDEFINED`.

### Use Case 3: Graph a function and explore it
**Actor:** user. **Lead:** Haoyu Wang.

**Main flow**
1. The popup offers **Graph** when `GraphCheckInteractor.canGraph` accepts the LaTeX.
2. On a background executor (`PopupCardTool`), `GraphController` calls `GraphFunctionInteractor`, which tries each reading in turn: `y = f(x)` curve, then `z = f(x, y)` surface, then an implicit `x y z` surface (`ImplicitSurfaceReader`, meshed with surface nets), then an implicit `x y` curve (`ContourTracer`).
3. The plot is saved in a per-graph session (`InMemoryGraphSessionDataAccessObject`). `GraphPresenter` fills `GraphViewModel`.
4. A `GraphCard` appears on the canvas.
5. Pan, zoom, reset, trace (snaps to roots and extrema) and coordinate lookup go through `GraphExploreController` → `ExploreGraphInteractor` on the same session.

**Alternative flows**
- *Invalid range* (min ≥ max): a fail view with the reason.
- *A 2D curve and a 3D surface on one graph:* rejected with a message.
- *An implicit equation combined with another function:* rejected. Implicit equations are graphed on their own.
- *A lassoed formula dropped on a graph card:* added to that graph as another layer.

### Use Case 4: Draw a phase portrait
**Actor:** user. **Lead:** Haoyu Wang.

**Main flow**
1. For an ODE such as `y' = …`, `dy/dx = …`, a dot-notation ODE, `y'' = …` or a two-line system (`PhaseCheckInteractor`), the popup offers **Phase Portrait**.
2. `PhasePortraitInteractor` parses the equation (`DifferentialEquationParser`) and builds a `PhasePlot`: an arrow or slope field with equilibria.
3. `PhasePresenter` fills `PhaseViewModel`, and a `PhaseCard` is drawn on the canvas.
4. Hover traces a solution (`SolutionTracer`, RK4). Clicking pins or unpins a solution.

**Alternative flows**
- *Unparseable equation:* "Cannot draw …".
- *Undefined everywhere in the window:* rejected before drawing.

### Use Case 5: Browse, reuse and delete History
**Actor:** user. **Lead:** Bojun Yang.

**Main flow**
1. Calculate, Graph, Phase Portrait, Recognize, and canvas screenshots each record an entry through `MathLabCollector` → `HistoryInteractor`.
2. Entries are de-duplicated by a content key. A calculation replaces any formula-only entry for the same LaTeX.
3. Each entry is written atomically to `~/.mathlab/history/<contentKey>.properties` (`FileHistoryRepository`).
4. The History panel lists the entries newest first. The user can delete one, clear all, or reuse an entry on the canvas or in PDF Studio.

**Alternative flows**
- *Disk write fails:* the error is printed to stderr and the canvas continues (`MathLabCollector.persist`).
- *Erasing ink:* never deletes History entries (`PdfStudioLauncher.synchronizeCanvas`).

### Use Case 6: Build and export a PDF document
**Actor:** user. **Lead:** Bojun Yang.

**Main flow**
1. The user opens PDF Studio and places materials (formulas, results, graphs, ink screenshots) from the library or History, or drags lassoed ink onto a page.
2. `AutoLayoutInteractor` lays out imported materials on A4 pages. `DocumentEditor` handles editing and undo/redo.
3. The user adds text, structure headings, tables and columns. Inline formulas are typeset by the bundled pdfTeX, or by JLaTeXMath if pdfTeX is unavailable.
4. **Export PDF** → `PdfExportInteractor` → `PdfBoxOutputAdapter` → `PdfExporter` writes A4 pages. A final appendix lists each formula's LaTeX source as copyable text.
5. Documents are saved as `~/.mathlab/pdf-documents/<id>.mlpdf`. Each file is a ZIP holding a LaTeX project: `main.tex` plus figures (`TexDocumentCodec`). A separate recovery draft (`last-session.recovery`) is kept as well.

**Alternative flows**
- *Export or save fails:* an "Export failed" message is shown.
- *A corrupt saved document:* skipped when listing, so the other documents still appear.

### Use Case 7: Save and open canvases
**Actor:** user. **Lead:** Bojun Yang.

**Main flow**
1. **Save** (Cmd/Ctrl+S) or **Save As** (Cmd/Ctrl+Shift+S) snapshots the ink, formulas, answers, graphs and view into a `CanvasState`.
2. `CanvasWorkspace` assigns a UUID and `FileCanvasRepository` writes `~/.mathlab/canvases/<id>.mlcanvas`.
3. **Open** lists saved canvases newest first. Rename and delete are also available.
4. At startup the most recently saved canvas is reopened automatically.

**Alternative flows**
- *Closing or opening with unsaved changes:* a save / discard / cancel prompt.
- *A corrupt save file:* skipped, so it can't hide other saves or crash startup.

### Supporting behaviour: canvas undo/redo
Every canvas edit (stroke, erase, selection move or recolor, clear, picture edit, zoom, view reset) runs as a `Command` through one `CommandHistory`, limited to 100 steps. Commands restore canvas content from a `CanvasMemento`. Consecutive zoom notches merge into a single undo step.

---

## Minimal Viable Product (MVP)

Leads were determined from Git: who authored the interactor, controller/presenter and UI wiring for each use case. To see history that some merges hide, run `git log --full-history`.

| Team Member | MVP Use Case | Main code |
|---|---|---|
| Yuanmo (Frank) Zha | UC1 Recognize a handwritten formula | `model/`, `data_access/CropScale`, `data_access/FormulaImagePreprocessor`, `src/neutral network/` |
| Haoxiang Zhao | UC2 Calculate a formula (and typesetting answers on the canvas) | `use_case/evaluate/`, `interface_adapter/evaluate/`, `entity/` math engine, `view/answer/`, `view/canvas/AnswerCanvasPage` |
| Haoyu Wang | UC3 Graph, UC4 Phase portrait, UC2a Integrals | `use_case/graph_function`, `explore_graph`, `phase_portrait`, `explore_phase`, `integrate/`, `data_access/newton/`, `view/graph/` |
| Bojun (Eric) Yang | UC5 History, UC6 PDF export, UC7 Saved canvases | `history/`, `pdf_editor/`, `workspace/`, `view/board/` |

The board layout and glass UI (`view/board`, `view/glass`) were written mostly by Bojun Yang, with contributions from the others.

---

## Entities

These classes have no dependency on Swing or on storage (checked: no `javax.swing` or `java.awt` imports under `entity/`, `use_case/`, `history/domain`, `workspace/domain` or `pdf_editor/domain`).

### Stroke / InkPoint (`entity`)
- `Stroke`: `points: List<InkPoint>`. Methods: `addPoint`, `getPoints` (unmodifiable), `isEmpty`.
- `InkPoint`: `x`, `y` (canvas pixels), `timeMillis`.

### Node: the expression tree (`entity.node`)
- Abstract class with 15 subclasses: `NumberNode`, `VariableNode`, `BinaryNode`, `UnaryNode`, `CallNode`, `FunctionNode`, `RelationNode`, `DerivativeNode`, `LimitNode`, `SeriesNode`, `QuantifierNode`, `SetLiteralNode`, `VectorNode`, `PlusMinusNode`, `LiteralNode`.
- Methods: `evaluate(Context): Value`, `accept(NodeVisitor)`, `collectFreeVariables`, `isCondition`, `containsDerivative`, `canBeInfinite`, `isApproximate`.

### Value (`entity.value`)
- Abstract result type: `NumberValue`, `BooleanValue`, `VectorValue`, `FiniteSetValue`, `NumberSetValue`. Traversed with `ValueVisitor`.

### Context and UserFunction (`entity`)
- `Context`: `functions: Map<String, UserFunction>`, variable bindings, `signMask` (which `\pm` branch is being evaluated), call `depth` (max 50), a shared step `Budget` (max 3,000,000 steps) and the derivative strategy.
- `UserFunction`: `name`, `parameters: List<String>`, `body: Node`, `bodyText`.

### Integral (`entity.integral`)
- `integrand` and `lower`/`upper` (token lists), `variable`. `isDefinite()` is true when both bounds are present.

### Plot, Viewport and GraphDefinition (`entity.graph`)
- `Plot` (interface): `getLatex`, `getViewport`, `getHome`, `lookingAt(Viewport)`, `trace(x, y, snapX)`, `accept(PlotVisitor)`. Implemented by `CurvePlot`, `SurfacePlot`, `ImplicitPlot` (x y z) and `ImplicitCurvePlot` (x y).
- `Viewport`: `xMin`, `xMax`, `yMin`, `yMax` (immutable).
- `GraphDefinition` (record): `functions: List<String>`, `x`/`y`/`z: Range`, `camera`. The portable form used to save graphs into History, canvases and documents.

### DifferentialEquation (`entity.phase`)
- `latex`, `kind` (`SLOPE_FIELD` or `PHASE_PLANE`), `horizontalName`, `verticalName`, and the two rate functions `dh`, `dv`.

### HistoryEntry (`history.domain`)
- Record: `id`, `kind` (`FORMULA`, `CALCULATION`, `GRAPH`, `INK`), `title`, `formula`, `result`, `png`, `imageWidth`, `imageHeight`, `createdAt`, `graphDefinition`.
- Methods: `contentKey()` (used for de-duplication), `revisitedAt(Instant)`.
- The constructor validates text lengths, PNG size (≤ 12 MB) and the PNG signature.

### SavedCanvas / CanvasState (`workspace.domain`)
- `SavedCanvas`: `id` (UUID), `name`, `modifiedAt`, `state`.
- `CanvasState`: `ink`, `formulas`, `assets`, `zoom`, `offsetX`, `offsetY`.

### PdfDocument / PdfMaterial (`pdf_editor.domain`)
- `PdfDocument`: per-page lists of `Placement` (material, bounds, note text and spans, image layer, anchor mode) and per-page body text. A4 constants (`PAGE_WIDTH = 595`, `PAGE_HEIGHT = 842`). Methods: `addPage`, `placements`, `body`, `setBody`, `copy`.
- `PdfMaterial`: `id`, `title`, `formula`, `result`, `imagePng`, `imageWidth`, `imageHeight`, `graphDefinition`. Methods: `isGraph`, `isInteractiveGraph`, `revised`, `withText`.

---

## API Usage

**API Name:** Newton (a public micro-service for symbolic math; no API key)

**Documentation:** <https://github.com/aunyks/newton-api>

**How it is used in the program:**
- Only the `integrate` operation is called: `GET https://newton.vercel.app/api/v2/integrate/<url-encoded expression>`. A source comment explains that the `area` endpoint was avoided because it returned wrong numbers.
- `NewtonQueryWriter` converts the integrand tokens into Newton's syntax, with the variable renamed to `x`. `NewtonResultReader` converts the returned antiderivative back into LaTeX and restores the original variable.
- Definite integrals: only the antiderivative comes from Newton. `F(b) − F(a)` is computed by penTex's own evaluator.
- The HTTP client is the JDK's `java.net.http.HttpClient` (`JdkNewtonHttp`), behind the `NewtonHttp` interface, so tests replace it with a fake.

**Status:** called successfully. A live request during this README rebuild (2026-12-01) returned `{"operation":"integrate","expression":"x^2","result":"1/3 x^3"}`. Without network access, integrals fail with the "offline" message. Everything else works offline.

**History:** graphs first used the QuickChart image API (commit `662ba4b`). Commit `84b38d5` replaced it with the local Java2D plots used now.

### Libraries (from `pom.xml`)

| Library | Version | Used for |
|---|---|---|
| DJL `ai.djl:api` + `ai.djl.pytorch:pytorch-engine` | 0.39.0 | Loading and running the TorchScript recognition model (`model/`) |
| Apache PDFBox | 2.0.30 | Building, previewing and saving PDFs; rendering pdfTeX output |
| `de.rototor.pdfbox:graphics2d` | 0.47 | Drawing Java2D content into PDFs as vectors |
| JLaTeXMath | 1.0.7 | Typesetting LaTeX in Swing (fallback when pdfTeX is unavailable) |
| JUnit Jupiter | 5.10.2 | Tests |

The bundled pdfTeX in `tex-engine/` is a set of TeX Live components (pdftex and kpathsea binaries for macOS and Windows, plus a minimal `texmf` tree). It runs as a separate process.

---

## Design Diagrams

### Architecture

The code is organised by Clean Architecture layers. Dependency direction was checked against the imports.

```mermaid
flowchart TB
    subgraph Frameworks["Frameworks & drivers"]
        view["view/* (Swing)<br/>DrawingCanvas, AnswerCanvasPage,<br/>GraphCard, BoardWindow, PdfPanel"]
        da["data_access/*<br/>VitalMiniFormulaRecognizer, Newton gateway,<br/>in-memory session DAOs"]
        files["history/, workspace/, pdf_editor/ data_access<br/>(files under ~/.mathlab)"]
        model["model/ (DJL + TorchScript)"]
        tex["pdf_editor.data_access.PdfTexTypesetter<br/>(bundled pdfTeX process)"]
    end
    subgraph Adapters["Interface adapters"]
        ia["interface_adapter/*<br/>Controllers, Presenters, ViewModels,<br/>FormulaRecognizer port, canvas Commands"]
    end
    subgraph UseCases["Use cases"]
        uc["use_case/*  history/use_case<br/>workspace/use_case  pdf_editor/use_case"]
    end
    subgraph Entities["Entities"]
        ent["entity/*  history/domain<br/>workspace/domain  pdf_editor/domain"]
    end
    app["app/ (composition root)<br/>Main, StackedAppBuilder,<br/>CalculationModule, GraphModule"]

    app --> view & ia & uc & da & files & model
    view --> ia
    ia --> uc
    uc --> ent
    da -. implements ports .-> uc
    da -. implements .-> ia
    da --> model
    files -. implements ports .-> uc
    newton[(Newton API)]
    da --> newton
```

| Package | Responsibility |
|---|---|
| `app` | Composition root. `Main` loads the model, finds the TeX engine and builds the window. `StackedAppBuilder` wires the canvas, History and PDF panels. `CalculationModule` and `GraphModule` assemble the controller → interactor → presenter chains. `WindowShortcuts` and `WindowLifecycle` handle keys and close confirmation. |
| `entity` | The math engine (lexer, parser, expression tree, values, solver, symbolic derivatives, limits, series), integrals, graph and phase models, and ink strokes. |
| `use_case` | Interactors and their boundaries: `evaluate` (calculate plus the popup checks), `integrate`, `graph_function`, `explore_graph`, `graph_check`, `phase_portrait`, `explore_phase`, `phase_check`, and `command` (undo/redo). |
| `interface_adapter` | Controllers, presenters and view models for each use case. Also the `FormulaRecognizer` port, canvas `Command`/`Memento` classes, and answer formatting (`AnswerFormatter`, `CanvasLatex`). |
| `data_access` | Adapters for the ports: the handwriting recognizer, the Newton API gateway, and in-memory stores for user functions and graph/phase sessions. |
| `model` | DJL inference: device selection (CUDA → Apple MPS → CPU), the TorchScript method calls, and beam search. |
| `history`, `workspace` | Feature modules split internally into `domain` / `use_case` / `adapter` / `data_access`. |
| `pdf_editor` | PDF Studio. The same internal split plus `rendering` (document layout and drawing) and `view`. |
| `view` | Swing UI: canvas and tools (`drawing`), popup and answer pages (`canvas`), answer typesetting (`answer`), graph cards (`graph`), the window shell and panels (`board`), and the glass-styled controls (`glass`). |

**What the import scan shows.** Nothing in `entity` or `use_case` imports Swing, AWT, `view` or `data_access`. In `interface_adapter`, only `FormulaRecognizer` and `CanvasHistorySelection` touch AWT, and both only for `BufferedImage`. The rules are not followed everywhere:
- `view.board.CanvasWorkspaceDialogs` and the PDF document views call `CanvasWorkspace` / `PdfWorkspace` directly, with no controller in between.
- Views import a few entities directly: `Stroke`, `InkPoint`, `InkEditor`, `EquationDisplay` and `GraphDefinition`.
- Recognition has no interactor. The view calls the `FormulaRecognizer` port, and `VitalMiniFormulaRecognizer` implements it.
- `history.adapter` and `pdf_editor.adapter` import each other's domain classes (History ↔ PDF materials).

**Design patterns found in the code**
- *Command + Memento:* canvas undo/redo (`use_case.command`, `interface_adapter.canvas`).
- *Visitor:* `NodeVisitor`, `ValueVisitor`, `PlotVisitor`.
- *Observer:* view models use `PropertyChangeSupport`. Canvas listeners keep History and PDF Studio in sync.
- *Wrappers that implement the same boundary:* `IntegralRouter` in front of `EvaluateInteractor`, `NoiseFreeOutput` around the presenter, `IntegralCalculateCheck` around `CalculateCheckInteractor`.
- *Adapter:* `VitalMiniFormulaRecognizer`, `PdfBoxOutputAdapter`, `DrawingCanvasSnapshotAdapter`.
- *Builder / factory:* `StackedAppBuilder`, `GraphModule` session suppliers, `PdfStudioLauncher.create`.

**Threads.** Swing work happens on the event thread. Recognition and calculation share one single-thread executor (`answer-worker`), so jobs never race on the view model. Each graph or phase card tool has its own executor. pdfTeX typesetting runs on a `pdftex-formulas` thread and caches results on disk.

### UML Class Diagram: Calculate (UC2 / UC2a)

```mermaid
classDiagram
    direction LR
    class EvaluateController {
        +execute(String latex)
    }
    class EvaluateInputBoundary {
        <<interface>>
        +execute(EvaluateInputData)
    }
    class IntegralRouter {
        +execute(EvaluateInputData)
    }
    class EvaluateInteractor {
        -FunctionDataAccessInterface functions
        -EvaluateOutputBoundary presenter
        +execute(EvaluateInputData)
    }
    class IntegrateInteractor {
        +execute(IntegrateInputData)
    }
    class IntegrateInputBoundary {
        <<interface>>
    }
    class AntiderivativeGateway {
        <<interface>>
        +find(Integral) Antiderivative
    }
    class NewtonAntiderivativeGateway
    class FunctionDataAccessInterface {
        <<interface>>
        +getAllFunctions() Map
    }
    class InMemoryFunctionDataAccessObject
    class EvaluateOutputBoundary {
        <<interface>>
        +prepareValuesView(...)
        +prepareSolutionsView(...)
        +prepareIntervalsView(...)
        +prepareExpressionView(...)
        +prepareUncalculableView(...)
        +prepareInvalidView(...)
    }
    class IntegrateOutputBoundary {
        <<interface>>
    }
    class EvaluatePresenter
    class IntegratePresenter
    class MathLabViewModel {
        +RESULT
        +getState() MathLabState
        +firePropertyChanged(String)
    }
    class AnswerWorker

    EvaluateController --> EvaluateInputBoundary
    IntegralRouter ..|> EvaluateInputBoundary
    EvaluateInteractor ..|> EvaluateInputBoundary
    IntegralRouter --> IntegrateInputBoundary : integrals
    IntegralRouter --> EvaluateInputBoundary : everything else
    IntegrateInteractor ..|> IntegrateInputBoundary
    IntegrateInteractor --> AntiderivativeGateway
    NewtonAntiderivativeGateway ..|> AntiderivativeGateway
    EvaluateInteractor --> FunctionDataAccessInterface
    InMemoryFunctionDataAccessObject ..|> FunctionDataAccessInterface
    EvaluateInteractor --> EvaluateOutputBoundary
    EvaluatePresenter ..|> EvaluateOutputBoundary
    IntegrateInteractor --> IntegrateOutputBoundary
    IntegratePresenter ..|> IntegrateOutputBoundary
    EvaluatePresenter --> MathLabViewModel
    IntegratePresenter --> MathLabViewModel
    AnswerWorker --> EvaluateController
    AnswerWorker ..> MathLabViewModel : listens
```

### Sequence Diagram: write a formula, Calculate, answer on the canvas

```mermaid
sequenceDiagram
    actor User
    participant Page as AnswerCanvasPage (EDT)
    participant Canvas as SharedCanvas / CanvasFormulaReader
    participant Worker as AnswerWorker (answer-worker thread)
    participant Rec as VitalMiniFormulaRecognizer
    participant Model as vital_mini (DJL)
    participant Ctrl as EvaluateController
    participant Router as IntegralRouter
    participant Int as EvaluateInteractor
    participant Pres as EvaluatePresenter
    participant VM as MathLabViewModel

    User->>Page: writes ink ending in "=" and pauses 500 ms
    Page->>Canvas: capture the formula (strokes rendered to an image)
    Canvas-->>Page: FormulaCapture
    Page->>Worker: recognize(CaptureReader.read(capture))
    Worker->>Rec: recognize(capture image)
    Rec->>Rec: FormulaImagePreprocessor.prepare (CropScale)
    Rec->>Model: generate(image, beamWidth = 3)
    Model-->>Rec: LaTeX
    Rec-->>Worker: LaTeX
    Worker-->>Page: recognized(latex) via invokeLater
    Page->>Page: PopupGate allows? show popup
    User->>Page: clicks Calculate
    Page->>Worker: calculate(latex)
    Worker->>Ctrl: execute(latex)
    Ctrl->>Router: execute(EvaluateInputData)
    Router->>Int: execute(...) (not an integral)
    Int->>Pres: prepareValuesView / prepareSolutionsView / ...
    Pres->>VM: set state, firePropertyChanged(RESULT)
    VM-->>Worker: propertyChange(RESULT)
    Worker-->>Page: CalculationOutcome via invokeLater
    Page->>Canvas: showTypesetAnswer(id, revision, ...)
    Page->>Page: pdfResultSink.accept(id, latex, result) → PDF Studio library + History
```

### Sequence Diagram: Graph a formula

```mermaid
sequenceDiagram
    actor User
    participant Popup as PopupGraphing (card tool executor)
    participant GC as GraphController
    participant GI as GraphFunctionInteractor
    participant Parser as LatexFunctionParser / Implicit readers
    participant DAO as InMemoryGraphSessionDataAccessObject
    participant GP as GraphPresenter
    participant GVM as GraphViewModel
    participant Card as GraphCard (EDT)
    participant EX as ExploreGraphInteractor

    User->>Popup: clicks Graph
    Popup->>GC: execute(latex, ranges)
    GC->>GI: execute(GraphFunctionInputData)
    GI->>Parser: parse / parseSurface / read implicit
    Parser-->>GI: MathFunction | SurfaceFunction | ImplicitSurface | ImplicitCurve
    GI->>DAO: save(plot)
    GI->>GP: prepareCurveView / prepareSurfaceView (via PlotPublisher)
    GP->>GVM: set GraphState, fire "graphState"
    GVM-->>Card: propertyChange → invokeLater(repaint)
    User->>Card: drag / scroll / hover
    Card->>EX: pan / zoom / trace (via GraphExploreController)
    EX->>DAO: current(), then save(plot in new viewport)
    EX->>GP: prepareCurveView / prepareSurfaceView (fresh = false), prepareTraceView
```

---

## How to Run

### Requirements
- **JDK 17 or newer.** `pom.xml` sets `maven.compiler.release` to 17.
- **Maven 3.**
- **macOS or Windows.** The bundled pdfTeX has binaries only for these two. On other systems, formulas fall back to JLaTeXMath; nothing else was checked there.
- **Internet access:**
  - *first launch:* DJL's PyTorch engine downloads its native library into its cache (`~/.djl.ai`), unless `ENGINE_CACHE_DIR` or a local `.runtime/djl` points to one already populated;
  - *integrals*, which call the Newton API.

Both of these are committed to the repository directly (no Git LFS), so a plain clone includes them:
- the trained model in `src/main/java/model/checkpoints/`: `model_ops.pt` (about 46 MB, loaded at runtime) and `model.pt` (about 56 MB, the training checkpoint);
- the TeX tree in `tex-engine/` (about 64 MB).

### Build and launch

Run these from the repository root. The model and tokenizer paths are resolved relative to the working directory (`Main`, `vital_mini.generate`, `CropScale.DEFAULT_PATH`).

```bash
git clone https://github.com/ZzzymFr/penTex.git
```

```bash
cd penTex
```

```bash
mvn compile exec:java
```

The exec plugin's main class is `app.Main`. Startup:
1. writes a log to `logs/<yyyy-MM-dd-HH-mm-ss>.log`
2. loads `model_ops.pt` and checks that it contains every required TorchScript method
3. finds `tex-engine/` and pre-builds the TeX format in the background
4. installs the cross-platform glass look
5. opens the **Math Lab** window (1280×790) and reopens the most recently saved canvas

If the model fails to load, the app prints `Application failed: …` and exits with status 1.

### Using it
1. Write a formula with the pen, ending with `=`, for example `2x+1=5` or `\frac{d}{dx}(x^2+x)=`. Pause briefly.
2. In the popup, choose **Calculate**, **Graph**, **Phase Portrait** or **Recognize** (save to History only). Lasso existing ink to bring the popup up again.
3. Open the History panel or PDF Studio from the board to reuse results. Use **Export PDF** to write a file.

These answers are asserted by the test suite (`src/test/java/use_case/evaluate`):

| Input LaTeX | Answer shown |
|---|---|
| `\frac{d}{dx}(x^2+x)` | `= 2x+1` |
| `\sum_{i=1}^{n}i=55` | `n = 10` |
| `\sqrt{x}\geq0` | `x ≥ 0` |
| `e^{10x}>5` | `x > 0.16` |

### Keyboard shortcuts (`app/WindowShortcuts.java`)
| Action | macOS | Windows |
|---|---|---|
| Undo (canvas) | Cmd+Z | Ctrl+Z |
| Redo (canvas) | Cmd+Shift+Z or Ctrl+Y | Ctrl+Shift+Z or Ctrl+Y |
| Save / Save As | Cmd+S / Cmd+Shift+S | Ctrl+S / Ctrl+Shift+S |
| Leave PDF fullscreen | Esc | Esc |
| Toggle Reduce Motion | Cmd+Shift+M | Ctrl+Shift+M |

Canvas undo/redo is ignored while a text field or PDF Studio has focus. PDF Studio has its own undo/redo.

### Tests

```bash
mvn test
```

The suite has 1,880 JUnit 5 tests under `src/test/java`, arranged to match the main packages. The tests use fakes in place of the network and the real model weights, for example `NewtonHttp` and `VitalMiniFormulaRecognizer.ModelReader`.

`ModelOpsParityCheck`, `model/DecoderParityCheck` and `model/VitalMiniParityCheck` compare the Java model against reference outputs from the Python model. They are standalone `main` programs, not JUnit tests, so `mvn test` does not run them.

To run a single class:

```bash
mvn -Dtest=EvaluateInteractorTest test
```

**Known failure at commit `3465ad9`:** `pdf_editor.view.TablesFiguresColumnsEditingTest.multicolsBalanceTheSameWhileEditing` fails at zoom 0.5 (expected 327.0, got 497.0). The test was added in `8e96695`. All other tests pass, so `mvn test` currently ends in `BUILD FAILURE`.

### Configuration

No configuration file is needed. These optional settings are read at startup:

| Setting | Where it is read | Effect |
|---|---|---|
| `-Dmathlab.texEngine=<dir>` or env `MATHLAB_TEX_ENGINE` | `PdfTexTypesetter.locate` | Folder containing `macos/`, `windows/` and `texmf/`. Default: the nearest `tex-engine/` in the working directory or a parent of it. |
| `-Dmathlab.texWork=<dir>` | `PdfTexTypesetter.workFolder` | TeX format and cache folder. Defaults: `~/Library/Caches/MathLab/tex` (macOS), `%LOCALAPPDATA%\MathLab\tex` (Windows), otherwise `<tmp>/mathlab-tex`. |
| `ENGINE_CACHE_DIR` (DJL) | `ModelRuntime` | Where DJL looks for PyTorch natives. If unset and `.runtime/djl` exists, that folder is used. |

The inference device is chosen automatically (`InferenceDevice`): CUDA if usable, then Apple MPS on macOS, then CPU.

With exec:java, pass `-D` options on the Maven command line, for example `mvn compile exec:java -Dmathlab.texWork=/path/to/cache`. They become system properties of the Maven JVM that runs the app.

### Where data is stored

| Data | Location | Format |
|---|---|---|
| History | `~/.mathlab/history/` | one `.properties` file per entry; images in Base64; atomic replace |
| Saved canvases | `~/.mathlab/canvases/` | `<uuid>.mlcanvas` |
| PDF Studio documents | `~/.mathlab/pdf-documents/` | `<uuid>.mlpdf` and `last-session.recovery` |
| Logs | `./logs/` | one file per launch (ignored by Git) |

### Training the model (optional)

The Python sources in `src/neutral network/` (directory name as spelled in the repo) train the recognizer and export `model_ops.pt`. The Java app does not need them at runtime.

- Install dependencies with `python -m pip install -r requirement.txt` (CUDA 12.8 build of torch). On macOS use `src/neutral network/requirement-mac.txt`. Data download needs `src/neutral network/requirement-data.txt`.
- `data.py` prepares datasets (MathWriting, UniMER, HME100K, CROHME 2023). See `src/neutral network/DATASETS.md` and `TRAIN_DECODER.md`.
- `train.py` / `train_decoder.py` train, and `export_torchscript_ops.py` writes `checkpoints/model_ops.pt` and `model_ops.json`.
- The scripts resolve weights in a root-level `checkpoints/` folder. That folder is ignored by Git. In the authors' checkout it is a symlink to `src/main/java/model/checkpoints`, so create the same symlink before running the scripts from a fresh clone.
- Python unit tests use `unittest`: `python -m unittest discover -s "src/neutral network/tests"`.

---

## Notes

- **Project layout.**
  - `src/main/java`: application code, plus the model weights in `src/main/java/model/checkpoints`.
  - `src/main/resources/fonts`: the Kalam handwriting font (SIL OFL), used for answers on the canvas.
  - `src/test/java`: JUnit tests.
  - `src/neutral network`: Python training code and sample data.
  - `tex-engine`: the bundled pdfTeX.
  - `docs`: audit, use-case and contribution notes.
- **pdfTeX file mode.** `tex-engine/macos/pdftex` is stored in Git without the executable bit. At startup the app sets that bit itself (`PdfTexTypesetter.executable`), so `git status` shows a mode change on that file after the first run.
- **TeX sandbox.** pdfTeX runs as a separate process with no shell escape. Formulas that could read or write files are rejected before they reach TeX (`PdfTexTypesetter.acceptable`). Typeset results are cached by content hash.
- **Exported PDFs** end with an "Appendix - Copyable LaTeX Source" page listing the LaTeX for every non-graph material placed in the document.
- **Cross-platform rule.** [AGENTS.md](AGENTS.md) requires the same features and interactions on macOS and Windows. Shortcuts use the platform menu key, and storage paths come from `user.home` / `LOCALAPPDATA`.
- **No CI** is configured in the repository, and no code-style checker runs in the build.
- **License:** MIT ([LISCENCE](LISCENCE)).

### Project history (from Git)
- **Oct 7, 2025:** course template (Maven + `.gitkeep` layout).
- **Oct 20–26, 2026:** first Python training pipeline (`neutral_network` branch), handwriting canvas, US2 evaluator, and a first graph feature that used QuickChart.
- **Oct 26 – Nov 10:** the evaluator moved to a parsed expression tree, then gained inequalities, sets, vectors, derivatives, limits, series and logic. PDF editor introduced (`fa558bc`); layered Clean Architecture refactor of it (`eb19cfe`).
- **Nov 11–12:** one-board workspace that joins canvas, PDF editor and History (`241d78d`); canvas persistence (`0bce770`).
- **Nov 17–19:** beam search in Java (`d3ad61d`). Local Java2D graphs replace QuickChart (`84b38d5`). Phase portraits (`051c7cb`…`3829900`). Implicit x y z surfaces, integrals via Newton (`09de531`, `b884bc1`). Rename to penTex (`26ab3f7`).
- **Nov 24–30:** interactive graphs restorable across Canvas, History and PDF (`ccb3c31`). Package-wide CA/SOLID restructuring (`10eea42`, reverted and re-applied as `a2b4137`).
- **Dec 1:** PDF Studio switched to pdfTeX-typeset formulas, documents saved as LaTeX projects, tables, columns and structure (`8e96695`).
