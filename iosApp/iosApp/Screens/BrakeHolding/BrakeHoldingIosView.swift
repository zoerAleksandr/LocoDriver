import ComposeApp
import SwiftUI
import UIKit

@MainActor
struct BrakeHoldingIosView: View {
    var routeID: String? = nil
    var trainID: String? = nil
    private let source = IosViewModelHelper.shared.createBrakeHoldingSource()
    @State private var tab = 0
    @State private var mode: Int32 = 0
    @State private var weight = ""
    @State private var loco = ""
    @State private var axes = ""
    @State private var slope = ""
    @State private var shoes = ""
    @State private var issue: String?
    @State private var filling = false
    @State private var choosing = false
    @StateObject private var location = TrainMapLocationFinder()
    @State private var locationMessage: String?
    @State private var resolvingPosition = false
    @State private var choices: [IosHoldingTrain] = []
    @State private var loadedEntry = false
    @State private var surname = ""
    @State private var cause = ""
    @State private var section = ""
    @State private var path = ""
    @State private var messageTime = ""
    @AppStorage("brakeHolding.v1.started") private var started = 0.0
    @AppStorage("brakeHolding.v1.deadline") private var deadline = 10
    @AppStorage("brakeHolding.v1.steps") private var stepBits = 0
    @AppStorage("brakeHolding.v1.km") private var km = ""
    @AppStorage("brakeHolding.v1.picket") private var picket = ""
    @AppStorage("brakeHolding.v1.place") private var place = ""
    @AppStorage("brakeHolding.v1.train") private var number = ""
    @AppStorage("brakeHolding.v1.series") private var series = ""
    @AppStorage("brakeHolding.v1.loco") private var locoNumber = ""
    @State private var formerlyIdle = false
    @State private var managesIdle = false

    var body: some View {
        VStack(spacing: 0) {
            Picker("Раздел", selection: $tab) {
                Text("Расчёт").tag(0)
                Text("Порядок действий").tag(1)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal)
            if tab == 0 { calculation } else { actionChecklist }
        }
        .navigationTitle("Закрепление поезда")
        .navigationBarTitleDisplayMode(.inline)
        .onChange(of: tab) { _ in keepAwake() }
        .onChange(of: started) { _ in keepAwake() }
        .onAppear { keepAwake() }
        .onDisappear { restoreIdle(); location.cancel() }
        .task(id: location.fix?.id) { if let fix = location.fix { await findPosition(fix) } }
        .task {
            guard !loadedEntry else { return }
            loadedEntry = true
            if routeID != nil, trainID != nil { await prefill() }
        }
        .alert("Заполнить из маршрута", isPresented: Binding(get: { issue != nil }, set: { if !$0 { issue = nil } })) {
            Button("Понятно", role: .cancel) {}
        } message: { Text(issue ?? "") }
        .sheet(isPresented: $choosing) {
            NavigationStack {
                List(choices, id: \.trainId) { choice in
                    Button(choice.label) { apply(choice); choosing = false }
                }
                .navigationTitle("Выберите поезд")
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Закрыть") { choosing = false } } }
            }
        }
    }

    private var calculation: some View {
        Form {
            Section {
                Button { Task { await prefill() } } label: { Label("Заполнить из маршрута", systemImage: "tram") }
                    .disabled(filling)
                if filling { ProgressView() }
            }
            Section("Поезд") {
                decimal("Вес состава, т", $weight)
                decimal("Вес локомотива, т", $loco)
                TextField("Всего осей состава", text: $axes).keyboardType(.numberPad)
                Picker("Состав", selection: $mode) {
                    Text("По нагрузке на ось").tag(Int32(0))
                    Text("Груженый").tag(Int32(1))
                    Text("С порожними вагонами").tag(Int32(2))
                }
                if mode == 0, let w = Double(weight.replacingOccurrences(of: ",", with: ".")), w.isFinite,
                   let a = Int(axes), a > 0 {
                    Text("Нагрузка: \((w / Double(a)).formatted(.number.precision(.fractionLength(1)))) т/ось")
                        .foregroundStyle(.secondary)
                }
                Text("Расчёт для однородного состава. Смешанный состав не поддерживается.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            Section("Участок и средства") {
                decimal("Уклон (спуск), ‰", $slope)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack { ForEach(Array(stride(from: 6, through: 20, by: 2)), id: \.self) { n in
                        Button("\(n) ‰") { slope = "\(n)" }.buttonStyle(.bordered)
                    } }
                }
                TextField("Башмаков на локомотиве, шт", text: $shoes).keyboardType(.numberPad)
            }
            Section("Результат") { resultCard }
        }
        .scrollDismissesKeyboard(.interactively)
    }

    @ViewBuilder private var resultCard: some View {
        if let result = source.calculate(weight: weight, loco: loco, axes: axes, slope: slope, shoes: shoes, mode: mode) {
            LabeledContent("Требуется башмаков", value: "\(result.shoesRequired)")
            if result.impossible {
                Label("Имеющимися средствами закрепить нельзя", systemImage: "exclamationmark.triangle")
                    .foregroundStyle(.red)
            } else if let manual = result.manualAxles?.intValue, let wagons = result.manualWagons?.intValue, manual > 0 {
                Text(result.shoesUsed == 0 ? "Без башмаков" : "Башмаков: \(result.shoesUsed)")
                    .font(.headline)
                Text("\(manual) ручных осей (\(wagons) вагонов)").font(.headline)
            } else if result.shoesUsed >= result.shoesRequired {
                Label("Имеющихся башмаков достаточно", systemImage: "checkmark.circle").foregroundStyle(.green)
            }
            LabeledContent("Общая масса, т", value: result.totalMass.formatted())
            LabeledContent("Норма башмаков на 100 тс", value: result.shoesPer100.formatted())
            if result.slopeRoundedUp { Text("Уклон округлён вверх до \(result.slopeStepPermille) ‰") }
            if result.remainingMass > 0 { LabeledContent("Остаток массы, т", value: result.remainingMass.formatted()) }
            if let manual = result.manualAxles?.intValue, let wagons = result.manualWagons?.intValue, manual > 0 {
                Text("\(manual) осей / 4 → \(wagons) вагонов").font(.footnote)
                Text("На вагонах с раздельным торможением затормозите оба ручных тормоза.").foregroundStyle(.orange)
            }
            ForEach(Array(result.warnings.enumerated()), id: \.offset) { _, warning in
                Text(warning).font(.footnote).foregroundStyle(.orange)
            }
        } else {
            Text("Укажите подтверждённые массы состава и локомотива, уклон до 40 ‰ и тип состава. Если оси неизвестны, выберите тип вручную.")
                .foregroundStyle(.secondary)
        }
    }

    private var actionChecklist: some View {
        Form {
            Section("Время от остановки") {
                Picker("Срок запроса помощи", selection: $deadline) {
                    Text("10 минут").tag(10)
                    Text("5 минут").tag(5)
                }
                .pickerStyle(.segmented)
                Text("5 минут — только для машинистов МВПС на участках из установленного перечня. В выбранный срок ДСП/ДНЦ не вызывает бригаду (п. 13.6).")
                    .font(.footnote)
                if started > 0 {
                    TimelineView(.periodic(from: .now, by: 1)) { context in
                        let left = max(0, deadline * 60 - Int(max(0, context.date.timeIntervalSince1970 - started)))
                        Text(String(format: "%02d:%02d", left / 60, left % 60))
                            .font(.largeTitle.monospacedDigit()).foregroundStyle(left > 0 ? Color.primary : .red)
                    }
                    Button("Сбросить", role: .destructive) {
                        started = 0; deadline = 10; stepBits = 0; km = ""; picket = ""; place = ""
                    }
                } else {
                    Button("Остановились") { started = Date().timeIntervalSince1970 }
                }
                Text("Время контролирует помощник машиниста и докладывает машинисту.").font(.footnote)
            }
            Section("Действия бригады") {
                ForEach(holdingActionSteps.indices, id: \.self) { i in
                    let step = holdingActionSteps[i]
                    DisclosureGroup {
                        ForEach(Array(step.steps.enumerated()), id: \.offset) { _, line in Text(line).font(.callout) }
                        Toggle("Отметить выполненным", isOn: Binding(
                            get: { (stepBits & (1 << i)) != 0 },
                            set: { if $0 { stepBits |= 1 << i } else { stepBits &= ~(1 << i) } }
                        ))
                    } label: {
                        Label("\(i + 1). \(step.title)", systemImage: (stepBits & (1 << i)) != 0 ? "checkmark.circle.fill" : "circle")
                        Text(step.who).font(.caption).foregroundStyle(.secondary)
                    }
                }
                DisclosureGroup("Ограждение поезда") {
                    ForEach(holdingProtectionNotes.indices, id: \.self) { i in Text(holdingProtectionNotes[i]).font(.callout) }
                }
                Text("Для машинистов без помощника и ВСМВПС действуют отдельные документы (п. 13.2); при заклинивании колёсной пары — п. 13.8.")
                    .font(.footnote)
            }
            Section("Сообщения по радио") {
                Button { locationMessage = nil; location.locate() } label: {
                    Label(resolvingPosition || location.busy ? "Определяем место…" : "Определить место по GPS", systemImage: "location")
                }
                .disabled(resolvingPosition || location.busy)
                if let note = locationMessage ?? location.issue?.message {
                    Text(note).font(.footnote).foregroundStyle(.secondary)
                }
                TextField("Фамилия", text: $surname)
                TextField("Номер поезда", text: $number)
                TextField("Причина остановки", text: $cause)
                TextField("Километр", text: $km).keyboardType(.numberPad)
                TextField("Пикет", text: $picket).keyboardType(.numberPad)
                TextField("Номер пути", text: $path)
                TextField("Ближайшая станция", text: $place)
                TextField("Секция ТПС / ССПС", text: $section)
                TextField("Серия локомотива", text: $series)
                TextField("Номер локомотива", text: $locoNumber)
                TextField("Время сообщения (ЧЧ:ММ)", text: $messageTime)
                let data = HoldingRadioData(surname: surname, trainNumber: number, km: km, picket: picket,
                                            trackNumber: path, stretch: place, cause: cause, locoSection: section,
                                            locoSeries: series, locoNumber: locoNumber, time: messageTime)
                message("Сообщение об остановке", BrakeHoldingRadio.shared.stopMessage(d: data))
                message("Требование помощи", BrakeHoldingRadio.shared.helpLocoMessage(d: data))
                message("После личной проверки места", BrakeHoldingRadio.shared.verifiedPlaceMessage(d: data))
                Text("Время сообщения и подтверждения фиксируется на обороте ДУ‑61 или в ТУ‑152.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
        }
        .scrollDismissesKeyboard(.interactively)
    }

    private func message(_ title: String, _ body: String) -> some View {
        DisclosureGroup(title) {
            Text(body).textSelection(.enabled)
            Button { UIPasteboard.general.string = body } label: { Label("Скопировать", systemImage: "doc.on.doc") }
        }
    }

    private func decimal(_ label: String, _ value: Binding<String>) -> some View {
        TextField(label, text: value).keyboardType(.decimalPad)
    }

    private func prefill() async {
        guard !filling else { return }
        filling = true
        defer { filling = false }
        do {
            let item = try await source.prefill(routeId: routeID, trainId: trainID, nowMs: Int64(Date().timeIntervalSince1970 * 1000))
            if let message = item.issue { issue = message }
            else if item.trains.count == 1, let train = item.trains.first { apply(train) }
            else if !item.trains.isEmpty { choices = item.trains; choosing = true }
        } catch { issue = "Не удалось загрузить данные маршрута." }
    }

    private func apply(_ train: IosHoldingTrain) {
        weight = train.weight ?? weight; loco = train.locoWeight ?? loco
        axes = train.axles ?? axes; slope = train.slope ?? slope
        if started == 0 {
            number = train.label.hasPrefix("Поезд ") ? number : train.label
            series = train.series ?? series; locoNumber = train.number ?? locoNumber
        }
    }

    private func findPosition(_ fix: TrainMapLocationFix) async {
        let fallback = "Не удалось подтвердить место по профилю. Назовите километр и пикет по столбикам."
        guard #available(iOS 17.0, *), fix.accuracy >= 0, fix.accuracy <= 25 else {
            locationMessage = fallback; return
        }
        let old = [km, picket, place]
        resolvingPosition = true
        defer { resolvingPosition = false }
        let holder = IosViewModelHelper.shared.getAuthSessionHolder()
        do {
            guard let token = try await holder.currentToken(),
                  IOSProtectedProfileClient.Identity(accessToken: token) != nil else {
                locationMessage = "Для загрузки профиля войдите в аккаунт или назовите место по столбикам."; return
            }
            let catalog = try await IosViewModelHelper.shared.getAdvisorCatalogSource().load()
            let candidates = source.profileCandidates(catalog: catalog, latitude: fix.latitude, longitude: fix.longitude)
            guard (1...4).contains(candidates.count) else { locationMessage = fallback; return }
            var matches = Set<Int>()
            for item in candidates {
                try Task.checkCancellation()
                let profile = try await IOSProtectedProfileClient.shared.load(sectionID: item.id, version: Int(item.version)) {
                    guard let current = try await IosViewModelHelper.shared.getAuthSessionHolder().currentToken(),
                          current == token else { return nil }
                    return IOSProtectedProfileClient.Identity(accessToken: current)
                }
                guard let axis = profile.server?.gpsAxis?.position(latitude: fix.latitude, longitude: fix.longitude, accuracy: fix.accuracy)
                else { continue }
                let mileage = ProfileMileageInput(profile: profile)
                guard mileage.usesRailwayMileage, let index = mileage.picketIndex(at: axis) else {
                    locationMessage = fallback; return
                }
                matches.insert(index)
            }
            guard matches.count == 1, let index = matches.first else { locationMessage = fallback; return }
            guard try await holder.currentToken() == token else { return }
            let name = try? await source.nearestStation(latitude: fix.latitude, longitude: fix.longitude, token: token)
            guard !Task.isCancelled, try await holder.currentToken() == token, old == [km, picket, place] else { return }
            km = String(index / 10); picket = String(index % 10 + 1)
            if let name { place = name }
            locationMessage = "Подставлено по GPS. Сверьте место по километровому и пикетному столбикам."
        } catch {
            if !Task.isCancelled { locationMessage = fallback }
        }
    }

    private func keepAwake() {
        guard tab == 1, started > 0 else { restoreIdle(); return }
        if !managesIdle { formerlyIdle = UIApplication.shared.isIdleTimerDisabled; managesIdle = true }
        UIApplication.shared.isIdleTimerDisabled = true
    }

    private func restoreIdle() {
        if managesIdle { UIApplication.shared.isIdleTimerDisabled = formerlyIdle; managesIdle = false }
    }
}
