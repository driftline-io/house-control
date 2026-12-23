package com.houseconsole.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun SignInScreen(error: String?, onSignIn: () -> Unit) {
    val t = LocalWc.current
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("House", style = WcType.headlineLg, color = t.ink)
        Spacer(Modifier.height(8.dp))
        Text("Sign in with your Home Assistant account.", style = WcType.body, color = t.inkMuted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(32.dp))
        Button(onClick = onSignIn) { Text("Sign in with Home Assistant") }
        if (error != null) { Spacer(Modifier.height(16.dp)); Text(error, style = WcType.bodySm, color = t.alert, textAlign = TextAlign.Center) }
    }
}
