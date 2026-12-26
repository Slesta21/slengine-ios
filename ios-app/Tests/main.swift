import Foundation

// The same cases as the Android tests NextDraftTest, PhantomBanTest and SelectionTest.

var failures = 0
var count = 0
var current = ""

func expect<T: Equatable>(_ got: T, _ want: T, _ what: String = "", line: Int = #line) {
    count += 1
    guard got != want else { return }
    failures += 1
    print("FAILED \(current) (line \(line)) \(what): got \(got), expected \(want)")
}

func test(_ name: String, _ body: () -> Void) {
    current = name
    body()
}

runTrackerTests()
runHudTests()
runPoolTests()
runTurnTests()

print("\(count) checks, \(failures) failed")
exit(failures == 0 ? 0 : 1)
