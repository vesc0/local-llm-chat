import Foundation

/// Safe, zero-dependency recursive-descent math expression evaluator.
enum MathEvaluator {
    enum EvalError: LocalizedError {
        case invalidExpression(String)
        case divisionByZero

        var errorDescription: String? {
            switch self {
            case .invalidExpression(let detail): "Invalid expression: \(detail)"
            case .divisionByZero: "Division by zero"
            }
        }
    }

    static func evaluate(_ expression: String) throws -> String {
        // Strip thousand-separator commas (e.g. "1,250 * 2" -> "1250 * 2").
        let normalized = expression.replacingOccurrences(
            of: #"(?<=\d),(?=\d{3}\b)"#,
            with: "",
            options: .regularExpression
        )
        var parser = Parser(normalized)
        let value = try parser.parseExpression()
        parser.skipWhitespace()
        if !parser.isAtEnd {
            throw EvalError.invalidExpression("unexpected character '\(parser.peek() ?? " ")'")
        }
        guard value.isFinite else {
            throw EvalError.invalidExpression("result is not a finite number")
        }
        if value.rounded() == value, abs(value) < 1e15 {
            return String(Int64(value))
        }
        return String(format: "%.10g", value)
    }

    private struct Parser {
        private let chars: [Character]
        private var index = 0

        init(_ input: String) {
            self.chars = Array(input)
        }

        var isAtEnd: Bool { index >= chars.count }

        func peek() -> Character? {
            index < chars.count ? chars[index] : nil
        }

        mutating func skipWhitespace() {
            while let ch = peek(), ch.isWhitespace { index += 1 }
        }

        mutating func parseExpression() throws -> Double {
            var left = try parseTerm()
            while true {
                skipWhitespace()
                if peek() == "+" {
                    index += 1
                    left += try parseTerm()
                } else if peek() == "-" {
                    index += 1
                    left -= try parseTerm()
                } else {
                    break
                }
            }
            return left
        }

        private mutating func parseTerm() throws -> Double {
            var left = try parsePower()
            while true {
                skipWhitespace()
                if peek() == "*" || peek() == "×" {
                    index += 1
                    left *= try parsePower()
                } else if peek() == "/" || peek() == "÷" {
                    index += 1
                    let right = try parsePower()
                    guard right != 0 else { throw EvalError.divisionByZero }
                    left /= right
                } else if peek() == "%" {
                    index += 1
                    let right = try parsePower()
                    guard right != 0 else { throw EvalError.divisionByZero }
                    left = left.truncatingRemainder(dividingBy: right)
                } else {
                    break
                }
            }
            return left
        }

        private mutating func parsePower() throws -> Double {
            let base = try parseUnary()
            skipWhitespace()
            if peek() == "^" {
                index += 1
                let exponent = try parsePower()
                return pow(base, exponent)
            }
            return base
        }

        private mutating func parseUnary() throws -> Double {
            skipWhitespace()
            if peek() == "+" {
                index += 1
                return try parseUnary()
            }
            if peek() == "-" {
                index += 1
                return -(try parseUnary())
            }
            return try parsePrimary()
        }

        private mutating func parsePrimary() throws -> Double {
            skipWhitespace()
            guard let ch = peek() else {
                throw EvalError.invalidExpression("unexpected end of input")
            }

            if ch == "(" {
                index += 1
                let val = try parseExpression()
                skipWhitespace()
                guard peek() == ")" else {
                    throw EvalError.invalidExpression("missing closing ')'")
                }
                index += 1
                return val
            }

            if ch.isNumber || ch == "." {
                return try parseNumber()
            }

            if ch.isLetter {
                return try parseIdentifier()
            }

            throw EvalError.invalidExpression("unexpected '\(ch)'")
        }

        private mutating func parseNumber() throws -> Double {
            let start = index
            while let ch = peek(), ch.isNumber || ch == "." { index += 1 }
            if let ch = peek(), ch == "e" || ch == "E" {
                index += 1
                if let sign = peek(), sign == "+" || sign == "-" { index += 1 }
                while let d = peek(), d.isNumber { index += 1 }
            }
            let slice = String(chars[start..<index])
            guard let val = Double(slice) else {
                throw EvalError.invalidExpression("bad number '\(slice)'")
            }
            return val
        }

        private mutating func parseIdentifier() throws -> Double {
            let start = index
            while let ch = peek(), ch.isLetter || ch.isNumber { index += 1 }
            let name = String(chars[start..<index]).lowercased()

            skipWhitespace()
            if peek() == "(" {
                index += 1
                let arg = try parseExpression()
                skipWhitespace()
                guard peek() == ")" else {
                    throw EvalError.invalidExpression("missing ')' after \(name)")
                }
                index += 1
                switch name {
                case "sqrt": return sqrt(arg)
                case "abs": return abs(arg)
                case "sin": return sin(arg)
                case "cos": return cos(arg)
                case "tan": return tan(arg)
                case "log", "log10": return log10(arg)
                case "ln": return log(arg)
                case "floor": return floor(arg)
                case "ceil": return ceil(arg)
                case "round": return arg.rounded()
                default: throw EvalError.invalidExpression("unknown function '\(name)'")
                }
            }

            switch name {
            case "pi": return .pi
            case "e": return M_E
            default: throw EvalError.invalidExpression("unknown identifier '\(name)'")
            }
        }
    }
}
