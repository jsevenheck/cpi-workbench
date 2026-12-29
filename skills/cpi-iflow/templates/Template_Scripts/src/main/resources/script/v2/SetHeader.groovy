import com.sap.it.script.v2.api.Message

def Message processData(Message message) {
    message.setHeader("Template", "ran")
    return message
}
